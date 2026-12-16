package erp.inventory.stock.presentation;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.global.config.EmptyIndexParameterFilter;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 목록 파라미터(warehouseCodes, movementTypes)의 번호 붙은 형식 테스트 (재고 목록 S1, 이동 이력 M1 공통).
 * 리뷰에서 재현한 500을 400으로 막았는지, 정상 형식(번호 0부터, [])은 필터가 그대로 적용되는지 확인한다.
 *
 * 테스트 전용 창고 2개(WH-HQ-906, WH-BR-906)에 재고 1건씩, 이력 1건씩 넣는다.
 * -> 창고 하나를 고르면 1건, 둘 다 고르면 2건 (필터가 무시되면 시드 데이터까지 나와서 건수가 달라진다)
 * 이름 끝 []는 필터(EmptyIndexParameterFilter)가, 잘못된 번호는 인터셉터(IndexedParameterInterceptor)가 처리한다.
 * MockMvc 요청 URL의 [ ]는 그대로 쓴다: MockMvc는 실제 서버(Tomcat)와 달리 [ ]를 거절하지 않는다.
 * (curl로 실제 서버에 보낼 때는 %5B, %5D로 인코딩해야 한다)
 */
@SpringBootTest
@Transactional
class ListParameterBindingTest {

    private static final String STOCKS = "/api/inventory/stocks";
    private static final String MOVEMENTS = "/api/inventory/movements";
    private static final String HQ = "WH-HQ-906";
    private static final String BRANCH = "WH-BR-906";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmptyIndexParameterFilter emptyIndexParameterFilter;

    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // MockMvc는 필터를 자동으로 넣지 않는다 -> 실제 서버처럼 [] 변환 필터를 직접 추가
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(emptyIndexParameterFilter).build();
        given(itemClient.findAll()).willReturn(List.of(new ItemInfo("TEST-PART-L", "목록 테스트 부품", "기타", true)));

        warehouseRepository.save(Warehouse.create(HQ, "목록 파라미터 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "목록 파라미터 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        for (String warehouseCode : new String[]{HQ, BRANCH}) {
            jdbcTemplate.update("""
                    INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                    VALUES ('TEST-PART-L', ?, 10, 0, 0)
                    """, warehouseCode);
            jdbcTemplate.update("""
                    INSERT INTO stock_movements
                        (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                    VALUES ('TEST-PART-L', ?, 10, 'INBOUND', ?, 'HQ001', ?)
                    """, warehouseCode, "PO-LIST-" + warehouseCode, OffsetDateTime.now());  // 입고 번호 + 부품은 유일해야 한다
        }
    }

    @Test
    @DisplayName("재고 목록: 번호 붙은 창고 목록(0번부터)과 []도 받고 필터가 적용된다 (리뷰: warehouseCodes[0]이 500)")
    void stocksAcceptIndexedList() throws Exception {
        expectTotal(STOCKS + "?warehouseCodes[0]=" + HQ, 1);
        expectTotal(STOCKS + "?warehouseCodes[0]=" + HQ + "&warehouseCodes[1]=" + BRANCH, 2);
        expectTotal(STOCKS + "?warehouseCodes[]=" + HQ, 1);                                   // axios 기본 형식 (값 1개)
        expectTotal(STOCKS + "?warehouseCodes[]=" + HQ + "&warehouseCodes[]=" + BRANCH, 2);  // 값 2개 (전에는 "A,B"로 합쳐져 0건)
        expectTotal(STOCKS + "?warehouseCodes=" + HQ + "," + BRANCH, 2);                      // 기존 형식도 그대로
    }

    @Test
    @DisplayName("이동 이력: axios 기본 형식([])으로 유형을 여러 개 골라도 모두 적용된다 (전에는 0건 또는 400)")
    void movementsAcceptEmptyIndexForMultipleValues() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES ('TEST-PART-L', ?, -1, 'OUTBOUND', 'SO-LIST-001', 'HQ001', ?)
                """, HQ, OffsetDateTime.now());

        expectTotal(MOVEMENTS + "?warehouseCodes[]=" + HQ + "&movementTypes[]=INBOUND&movementTypes[]=OUTBOUND", 2);
        expectTotal(MOVEMENTS + "?warehouseCodes[]=" + HQ + "&warehouseCodes=" + BRANCH, 3);  // 두 형식을 섞어도 합친다
    }

    @Test
    @DisplayName("재고 목록: 앞 번호가 빠지면(warehouseCodes[1]만) 빈 자리가 생겨 400 (리뷰: 500)")
    void stocksRejectMissingIndex() throws Exception {
        expectBadRequest(STOCKS + "?warehouseCodes[1]=" + HQ);
        expectBadRequest(STOCKS + "?warehouseCodes[0]=" + HQ + "&warehouseCodes[2]=" + BRANCH);
    }

    @Test
    @DisplayName("이동 이력: 번호 붙은 목록과 []도 필터가 적용된다")
    void movementsAcceptIndexedList() throws Exception {
        expectTotal(MOVEMENTS + "?warehouseCodes[0]=" + HQ, 1);
        expectTotal(MOVEMENTS + "?warehouseCodes[]=" + HQ + "&warehouseCodes[]=" + BRANCH + "&movementTypes[]=INBOUND", 2);
        expectTotal(MOVEMENTS + "?warehouseCodes[0]=" + HQ + "&warehouseCodes[1]=" + BRANCH + "&movementTypes[0]=INBOUND", 2);
    }

    @Test
    @DisplayName("잘못된 번호(숫자 아님, 256 이상, 음수, 짝 없는 괄호)는 두 API 모두 400 (리뷰: [abc], [256]이 500)")
    void rejectInvalidIndex() throws Exception {
        String[] names = {
                "warehouseCodes[abc]",   // 숫자가 아님 (NumberFormatException -> 500이었음)
                "warehouseCodes[ 1]",    // 공백
                "warehouseCodes[256]",   // 자동 늘리기 한도 256칸 초과 (IndexOutOfBoundsException -> 500이었음)
                "warehouseCodes[1000]",  // 4자리
                "warehouseCodes[-1]",    // 음수 (M1에서는 조용히 무시되어 전체가 조회됐음)
                "warehouseCodes[0",      // 닫는 괄호 없음
                "warehouseCodes]0[",     // 괄호 순서가 거꾸로
        };
        for (String name : names) {
            expectBadRequest(STOCKS + "?" + name + "=" + HQ);
            expectBadRequest(MOVEMENTS + "?" + name + "=" + HQ);
        }
        expectBadRequest(MOVEMENTS + "?movementTypes[abc]=INBOUND");   // 리뷰에서 재현한 경우
        expectBadRequest(STOCKS + "?keyword[x]=패드");                 // 목록이 아닌 파라미터도 번호 형식은 같은 규칙
    }

    @Test
    @DisplayName("번호 255까지는 형식상 허용한다 (앞 번호가 비어 있어 400이 되는 것은 빈 자리 검사 때문)")
    void index255IsSyntaxValid() throws Exception {
        // 255는 인터셉터를 통과하고, 0~254가 비어 있어서 빈 자리 검사(isListElementsPresent)에서 400
        // 256은 인터셉터에서 막힌다. 두 경우 모두 응답 형식이 우리 오류 형식(error.code)인지 확인한다
        expectBadRequest(STOCKS + "?warehouseCodes[255]=" + HQ);
        expectBadRequest(MOVEMENTS + "?warehouseCodes[255]=" + HQ);
    }

    @Test
    @DisplayName("같은 이름에 번호 있는 형식과 없는 형식을 섞으면 두 API 모두 400 (리뷰: 잘못된 유형이 검증에서 빠져 200)")
    void rejectMixedIndexedAndPlain() throws Exception {
        expectBadRequest(MOVEMENTS + "?movementTypes[0]=MISSING&movementTypes[]=INBOUND");  // 리뷰에서 재현한 경우
        expectBadRequest(MOVEMENTS + "?movementTypes[0]=INBOUND&movementTypes=OUTBOUND");
        for (String url : new String[]{STOCKS, MOVEMENTS}) {
            expectBadRequest(url + "?warehouseCodes[0]=" + HQ + "&warehouseCodes[]=" + BRANCH);
            expectBadRequest(url + "?warehouseCodes[0]=" + HQ + "&warehouseCodes=" + BRANCH);
            // 번호 없는 형식끼리(name, name[])는 지금처럼 합친다
            expectTotal(url + "?warehouseCodes=" + HQ + "&warehouseCodes[]=" + BRANCH, 2);
        }
    }

    @Test
    @DisplayName("괄호가 두 번 이어지면 두 API 모두 400 (리뷰: warehouseCodes[][0]이 500)")
    void rejectDoubleBrackets() throws Exception {
        String[] names = {"warehouseCodes[][0]", "warehouseCodes[0][]", "warehouseCodes[0][0]", "warehouseCodes[][]"};
        for (String name : names) {
            expectBadRequest(STOCKS + "?" + name + "=" + HQ);
            expectBadRequest(MOVEMENTS + "?" + name + "=" + HQ);
        }
        expectBadRequest(MOVEMENTS + "?movementTypes[][0]=INBOUND");
    }

    @Test
    @DisplayName("앞에 0이 붙은 번호는 두 API 모두 400 (리뷰: [00]이면 창고 조건이 사라져 전체 조회)")
    void rejectLeadingZeroIndex() throws Exception {
        for (String name : new String[]{"warehouseCodes[00]", "warehouseCodes[01]", "warehouseCodes[007]"}) {
            expectBadRequest(STOCKS + "?" + name + "=" + HQ);
            expectBadRequest(MOVEMENTS + "?" + name + "=" + HQ);
        }
        expectBadRequest(MOVEMENTS + "?movementTypes[00]=INBOUND");
        expectTotal(STOCKS + "?warehouseCodes[0]=" + HQ, 1);   // 0 자체는 그대로 허용
    }

    // ===== 도우미 =====

    private void expectTotal(String url, int total) throws Exception {
        request(url)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(total));
    }

    private void expectBadRequest(String url) throws Exception {
        request(url)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    private ResultActions request(String url) throws Exception {
        return mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, token()));
    }

    // 테스트용 HQ 토큰 (서명은 검증하지 않으므로 아무 문자열)
    private static String token() {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS384\"}".getBytes(StandardCharsets.UTF_8));
        String payloadJson = """
                {"sub": "TEST001", "name": "테스터", "role": "%s", "tenancyType": "HQ", "tenancyCode": "HQ"}
                """.formatted(Role.HQ_STAFF.name());
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".signature";
    }
}
