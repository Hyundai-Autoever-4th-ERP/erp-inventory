package erp.inventory.stock.presentation;

import erp.inventory.global.auth.Role;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


/*
 * 재고 목록 API(S1) 테스트.
 *
 * 시드 데이터(801행)나 로컬에서 직접 넣은 데이터에 결과가 흔들리지 않도록,
 * 테스트 전용 창고(WH-HQ-904, WH-BR-904)와 재고를 만들어 그 창고로 필터링해서 검증한다.
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
public class StockControllerTest {

    private static final String URL = "/api/inventory/stocks";
    private static final String HQ = "WH-HQ-904";
    private static final String BRANCH = "WH-BR-904";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        // 테스트 전용 창고 (지점은 공급 본사가 필요하므로 본사를 먼저 저장)
        warehouseRepository.save(Warehouse.create(HQ, "재고조회 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "재고조회 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        // 본사 재고 3건: 정상 / 안전재고 미만 / 재고 없음
        insertStock(HQ, "TEST-PART-A", 100, 30, 50);  // OK   (가용 70)
        insertStock(HQ, "TEST-PART-B", 10, 0, 50);    // WARN
        insertStock(HQ, "TEST-PART-C", 0, 0, 50);     // GONE
        // 지점 재고 1건
        insertStock(BRANCH, "TEST-PART-A", 5, 0, 2);  // OK
    }

    @Test
    @DisplayName("HQ 사용자는 창고로 필터링한 재고를 sku 순으로 조회하고, 가용 재고와 상태가 계산되어 내려온다")
    void getStocksByWarehouse() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCode=" + HQ)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(1))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))                     // 기본 페이지 크기
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))
                .andExpect(jsonPath("$.data.content[0].currentStock").value(100))
                .andExpect(jsonPath("$.data.content[0].reservedStock").value(30))
                .andExpect(jsonPath("$.data.content[0].availableStock").value(70))  // 100 - 30
                .andExpect(jsonPath("$.data.content[0].status").value("OK"))
                .andExpect(jsonPath("$.data.content[1].status").value("WARN"))
                .andExpect(jsonPath("$.data.content[2].status").value("GONE"));
    }

    @Test
    @DisplayName("상태로 필터링하면 그 상태의 재고만 조회된다")
    void getStocksByStatus() throws Exception {
        String[][] cases = {{"OK", "TEST-PART-A"}, {"WARN", "TEST-PART-B"}, {"GONE", "TEST-PART-C"}};
        for (String[] c : cases) {
            getStocks(Role.HQ_STAFF, "HQ", "?warehouseCode=" + HQ + "&status=" + c[0])
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].sku").value(c[1]))
                    .andExpect(jsonPath("$.data.content[0].status").value(c[0]));
        }
    }

    @Test
    @DisplayName("sku는 대소문자 구분 없이 부분 일치로 검색한다")
    void searchBySku() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCode=" + HQ + "&sku=part-b")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-B"));
    }

    @Test
    @DisplayName("page, size로 나눠서 조회한다")
    void paging() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCode=" + HQ + "&page=1&size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.content.length()").value(1))          // 3건 중 마지막 1건
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-C"));
    }

    @Test
    @DisplayName("지점 사용자는 창고를 지정하지 않아도 자기 창고 재고만 조회된다")
    void branchUserSeesOwnWarehouseOnly() throws Exception {
        getStocks(Role.BRANCH_STAFF, BRANCH, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH));

        // 자기 창고를 명시해도 된다
        getStocks(Role.BRANCH_MANAGER, BRANCH, "?warehouseCode=" + BRANCH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    @DisplayName("지점 사용자가 다른 창고를 요청하면 403 FORBIDDEN")
    void branchUserCannotSeeOtherWarehouse() throws Exception {
        getStocks(Role.BRANCH_STAFF, BRANCH, "?warehouseCode=" + HQ)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("토큰이 없으면 401 UNAUTHORIZED")
    void unauthorized() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("검색 조건이 잘못되면 400 INVALID_INPUT_VALUE")
    void invalidSearchCondition() throws Exception {
        for (String query : new String[]{"?page=-1", "?size=0", "?size=101", "?status=XX", "?page=abc"}) {
            getStocks(Role.HQ_STAFF, "HQ", query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Test
    @DisplayName("sku 검색에서 %, _, \\는 와일드카드가 아니라 글자 그대로 비교한다 (그 문자가 들어 있는 품번만 조회)")
    void searchBySkuWithLikeSpecialCharacters() throws Exception {
        // 특수문자가 들어 있는 품번 3건 추가 (setUp의 TEST-PART-A, B, C에는 %, _, \가 없다)
        insertStock(HQ, "TEST_UNDERSCORE", 1, 0, 0);
        insertStock(HQ, "TEST%PERCENT", 1, 0, 0);
        insertStock(HQ, "TEST\\BACKSLASH", 1, 0, 0);  // 자바 문자열의 "\\"는 역슬래시 1개

        String[][] cases = {{"_", "TEST_UNDERSCORE"}, {"%", "TEST%PERCENT"}, {"\\", "TEST\\BACKSLASH"}};
        for (String[] c : cases) {
            // param(): 값을 그대로 쿼리 파라미터로 넣는다 (실제 HTTP 요청에서는 %는 %25, \는 %5C로 인코딩해서 보낸다)
            mockMvc.perform(get(URL).param("warehouseCode", HQ).param("sku", c[0])
                            .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].sku").value(c[1]));
        }
    }

    @Test
    @DisplayName("page * size(건너뛸 행 수)가 int 최댓값 2147483647을 넘으면 400 INVALID_INPUT_VALUE, 넘지 않으면 200")
    void pageOffsetLimit() throws Exception {
        // 107374182 * 20 = 2147483640 <= 2147483647 -> 조회 가능 (그 페이지에는 항목이 없다)
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCode=" + HQ + "&page=107374182&size=20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(0))
                .andExpect(jsonPath("$.data.totalElements").value(3));

        // 2147483647을 넘는 조합 -> 400 (검증하지 않으면 조회 단계에서 JPA 예외 -> 500)
        String[] queries = {
                "?page=107374183&size=20",   // 2147483660
                "?page=21474837&size=100",   // 2147483700
                "?page=2147483647&size=2"    // 4294967294 (int로 곱하면 넘쳐서 -2가 된다)
        };
        for (String query : queries) {
            getStocks(Role.HQ_STAFF, "HQ", query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }


    // ===== 도우미 =====

    private ResultActions getStocks(Role role, String tenancyCode, String query) throws Exception {
        return mockMvc.perform(get(URL + query).header(HttpHeaders.AUTHORIZATION, token(role, tenancyCode)));
    }

    // 테스트용 토큰 (서명은 검증하지 않으므로 아무 문자열). 지점 사용자는 tenancyCode가 자기 창고 코드
    private static String token(Role role, String tenancyCode) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS384\"}".getBytes(StandardCharsets.UTF_8));
        String tenancyType = tenancyCode.equals("HQ") ? "HQ" : "BRANCH";
        String payloadJson = """
                {"sub": "TEST001", "name": "테스터", "role": "%s", "tenancyType": "%s", "tenancyCode": "%s"}
                """.formatted(role.name(), tenancyType, tenancyCode);
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".signature";
    }

    // 재고 행 직접 생성 (재고 생성 API가 아직 없으므로 테스트 데이터는 SQL로)
    private void insertStock(String warehouseCode, String sku, int current, int reserved, int safety) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, ?, ?)
                """, sku, warehouseCode, current, reserved, safety);
    }
}
