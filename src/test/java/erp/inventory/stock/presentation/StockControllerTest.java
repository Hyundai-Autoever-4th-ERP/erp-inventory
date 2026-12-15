package erp.inventory.stock.presentation;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


/*
 * 재고 목록 API(S1) 테스트.
 *
 * 시드 데이터(801행)나 로컬에서 직접 넣은 데이터에 결과가 흔들리지 않도록,
 * 테스트 전용 창고(WH-HQ-904, WH-BR-904)와 재고를 만들어 그 창고로 필터링해서 검증한다.
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 * @MockitoBean ItemClient: 실제 Item 서비스 대신 가짜 부품 목록을 돌려준다 (테스트에는 Item 서비스가 없다)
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

    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        // 부품명: 이름순(가나다)이 sku순(A, B, C)과 반대가 되도록 정했다 -> 이름 정렬이 sku 정렬과 구분된다
        given(itemClient.findAll()).willReturn(List.of(
                new ItemInfo("TEST-PART-A", "와이퍼 블레이드", "외장", true),
                new ItemInfo("TEST-PART-B", "엔진오일", "엔진", true),
                new ItemInfo("TEST-PART-C", "브레이크 패드", "제동", false)));

        // 테스트 전용 창고 (지점은 공급 본사가 필요하므로 본사를 먼저 저장)
        warehouseRepository.save(Warehouse.create(HQ, "재고조회 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "재고조회 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        // 본사 재고 3건: 정상 / 안전재고 미만 / 재고 없음
        insertStock(HQ, "TEST-PART-A", 100, 30, 50);  // OK   (가용 70, 안전재고 대비 2.0)
        insertStock(HQ, "TEST-PART-B", 10, 0, 50);    // WARN (안전재고 대비 0.2)
        insertStock(HQ, "TEST-PART-C", 0, 0, 50);     // GONE (안전재고 대비 0)
        // 지점 재고 1건
        insertStock(BRANCH, "TEST-PART-A", 5, 0, 2);  // OK
    }

    @Test
    @DisplayName("기본 정렬은 부품명 오름차순이고, 부품명, 창고명, 가용 재고, 상태가 함께 내려온다")
    void getStocksByWarehouse() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(1))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))                     // 기본 페이지 크기
                // 브레이크 패드(C) -> 엔진오일(B) -> 와이퍼 블레이드(A)
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-C"))
                .andExpect(jsonPath("$.data.content[0].itemName").value("브레이크 패드"))
                .andExpect(jsonPath("$.data.content[0].status").value("GONE"))
                .andExpect(jsonPath("$.data.content[1].sku").value("TEST-PART-B"))
                .andExpect(jsonPath("$.data.content[1].status").value("WARN"))
                .andExpect(jsonPath("$.data.content[2].sku").value("TEST-PART-A"))
                .andExpect(jsonPath("$.data.content[2].warehouseName").value("재고조회 테스트 본사"))
                .andExpect(jsonPath("$.data.content[2].currentStock").value(100))
                .andExpect(jsonPath("$.data.content[2].reservedStock").value(30))
                .andExpect(jsonPath("$.data.content[2].availableStock").value(70))  // 100 - 30
                .andExpect(jsonPath("$.data.content[2].status").value("OK"))
                .andExpect(jsonPath("$.data.content[2].lastAdjustedAt").doesNotExist()); // 조정 이력 없음 -> null
    }

    @Test
    @DisplayName("상태로 필터링하면 그 상태의 재고만 조회된다 (과잉: 안전재고의 3배 초과)")
    void getStocksByStatus() throws Exception {
        insertStock(HQ, "TEST-PART-D", 151, 0, 50);  // 151 > 50 x 3 -> OVER
        insertStock(HQ, "TEST-PART-E", 150, 0, 50);  // 150 = 50 x 3 -> 아직 OK (초과가 아님)

        String[][] cases = {{"GONE", "TEST-PART-C"}, {"WARN", "TEST-PART-B"}, {"OVER", "TEST-PART-D"}};
        for (String[] c : cases) {
            getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&status=" + c[0])
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].sku").value(c[1]))
                    .andExpect(jsonPath("$.data.content[0].status").value(c[0]));
        }
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&status=OK&sort=SKU")
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))
                .andExpect(jsonPath("$.data.content[1].sku").value("TEST-PART-E"));
    }

    @Test
    @DisplayName("안전재고 0(미설정)은 정상으로 보고, 현재고가 0이면 재고 없음이다")
    void safetyStockNotSet() throws Exception {
        insertStock(HQ, "TEST-NOSAFETY-1", 5, 0, 0);
        insertStock(HQ, "TEST-NOSAFETY-2", 0, 0, 0);

        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&keyword=nosafety&sort=SKU")
                .andExpect(jsonPath("$.data.content[0].status").value("OK"))
                .andExpect(jsonPath("$.data.content[0].itemName").doesNotExist())  // Item에 없는 sku -> null
                .andExpect(jsonPath("$.data.content[1].status").value("GONE"));
    }

    @Test
    @DisplayName("통합 검색은 부품 코드 또는 부품명의 부분 일치다 (대소문자 무시)")
    void searchByKeyword() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&keyword=part-b")   // 부품 코드
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-B"));

        mockMvc.perform(get(URL).param("warehouseCodes", HQ).param("keyword", "패드")  // 부품명
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-C"));
    }

    @Test
    @DisplayName("통합 검색에서 %, _, \\는 특별한 의미 없이 글자 그대로 비교한다 (그 문자가 들어 있는 품번만 조회)")
    void searchByKeywordWithSpecialCharacters() throws Exception {
        // 특수문자가 들어 있는 품번 3건 추가 (setUp의 품번과 부품명에는 %, _, \가 없다)
        insertStock(HQ, "TEST_UNDERSCORE", 1, 0, 0);
        insertStock(HQ, "TEST%PERCENT", 1, 0, 0);
        insertStock(HQ, "TEST\\BACKSLASH", 1, 0, 0);  // 자바 문자열의 "\\"는 역슬래시 1개

        String[][] cases = {{"_", "TEST_UNDERSCORE"}, {"%", "TEST%PERCENT"}, {"\\", "TEST\\BACKSLASH"}};
        for (String[] c : cases) {
            // param(): 값을 그대로 쿼리 파라미터로 넣는다 (실제 HTTP 요청에서는 %는 %25, \는 %5C로 인코딩해서 보낸다)
            mockMvc.perform(get(URL).param("warehouseCodes", HQ).param("keyword", c[0])
                            .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].sku").value(c[1]));
        }
    }

    @Test
    @DisplayName("창고를 여러 개 고를 수 있다 (쉼표로 구분하거나 파라미터를 반복)")
    void multipleWarehouses() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "," + BRANCH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4));

        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&warehouseCodes=" + BRANCH + "&sort=WAREHOUSE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4))
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH))   // WH-BR < WH-HQ
                .andExpect(jsonPath("$.data.content[1].warehouseCode").value(HQ));
    }

    @Test
    @DisplayName("현재고, 안전재고 대비로 정렬한다 (방향 지정)")
    void sortByStockAndRatio() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&sort=CURRENT_STOCK&direction=DESC")
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))   // 100
                .andExpect(jsonPath("$.data.content[1].sku").value("TEST-PART-B"))   // 10
                .andExpect(jsonPath("$.data.content[2].sku").value("TEST-PART-C"));  // 0

        insertStock(HQ, "TEST-PART-Z", 999, 0, 0);  // 안전재고 미설정 -> 비율 없음 -> 방향과 상관없이 맨 뒤
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&sort=SAFETY_RATIO")
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-C"))   // 0.0
                .andExpect(jsonPath("$.data.content[1].sku").value("TEST-PART-B"))   // 0.2
                .andExpect(jsonPath("$.data.content[2].sku").value("TEST-PART-A"))   // 2.0
                .andExpect(jsonPath("$.data.content[3].sku").value("TEST-PART-Z"));
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&sort=SAFETY_RATIO&direction=DESC")
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))
                .andExpect(jsonPath("$.data.content[3].sku").value("TEST-PART-Z"));
    }

    @Test
    @DisplayName("최근 조정일은 조정(ADJUST) 이력의 가장 최근 시각이고, 초기 재고 등록(INITIAL-STOCK)은 제외한다")
    void lastAdjustedAt() throws Exception {
        insertMovement(HQ, "TEST-PART-B", 5, "ADJUST", "ADJ-1", Instant.parse("2026-12-01T00:00:00Z"));
        insertMovement(HQ, "TEST-PART-B", -1, "ADJUST", "ADJ-2", Instant.parse("2026-12-10T01:30:00Z"));   // 가장 최근
        insertMovement(HQ, "TEST-PART-B", 3, "INBOUND", "PO-1", Instant.parse("2026-12-12T00:00:00Z"));   // 입고는 조정이 아님
        insertMovement(HQ, "TEST-PART-A", 100, "ADJUST", "INITIAL-STOCK", Instant.parse("2026-12-11T00:00:00Z")); // 제외

        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&sort=LAST_ADJUSTED_AT&direction=DESC")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-B"))
                .andExpect(jsonPath("$.data.content[0].lastAdjustedAt").value("2026-12-10T10:30:00+09:00"))  // 한국 시간
                .andExpect(jsonPath("$.data.content[1].sku").value("TEST-PART-A"))       // 이력 없음(null)은 sku 순으로 뒤에
                .andExpect(jsonPath("$.data.content[1].lastAdjustedAt").doesNotExist())
                .andExpect(jsonPath("$.data.content[2].sku").value("TEST-PART-C"));
    }

    @Test
    @DisplayName("page, size로 나눠서 조회한다")
    void paging() throws Exception {
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&sort=SKU&page=1&size=2")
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
        getStocks(Role.BRANCH_MANAGER, BRANCH, "?warehouseCodes=" + BRANCH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    @DisplayName("지점 사용자가 다른 창고를 하나라도 요청하면 403 FORBIDDEN")
    void branchUserCannotSeeOtherWarehouse() throws Exception {
        for (String query : new String[]{"?warehouseCodes=" + HQ, "?warehouseCodes=" + BRANCH + "," + HQ}) {
            getStocks(Role.BRANCH_STAFF, BRANCH, query)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("Item 서비스 장애면 503 ITEM_SERVICE_UNAVAILABLE")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findAll()).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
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
        String longKeyword = "a".repeat(51);
        for (String query : new String[]{"?page=-1", "?size=0", "?size=101", "?status=XX", "?page=abc",
                "?sort=PRICE", "?direction=UP", "?keyword=" + longKeyword}) {
            getStocks(Role.HQ_STAFF, "HQ", query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&keyword=" + "a".repeat(50))  // 50자는 가능
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("page * size(건너뛸 행 수)가 int 최댓값 2147483647을 넘으면 400 INVALID_INPUT_VALUE, 넘지 않으면 200")
    void pageOffsetLimit() throws Exception {
        // 107374182 * 20 = 2147483640 <= 2147483647 -> 조회 가능 (그 페이지에는 항목이 없다)
        getStocks(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&page=107374182&size=20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(0))
                .andExpect(jsonPath("$.data.totalElements").value(3));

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

    // 이동 이력 직접 생성 (조정 API(A1)가 아직 없으므로 SQL로)
    private void insertMovement(String warehouseCode, String sku, int quantityChange,
                                String movementType, String referenceNo, Instant createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES (?, ?, ?, ?, ?, 'TEST001', ?)
                """, sku, warehouseCode, quantityChange, movementType, referenceNo, Timestamp.from(createdAt));
    }
}
