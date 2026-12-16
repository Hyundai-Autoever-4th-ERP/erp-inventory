package erp.inventory.stock.presentation;

import erp.inventory.global.auth.Role;
import erp.inventory.global.time.TimeZones;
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
import java.time.OffsetDateTime;
import java.util.Base64;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 이동 이력 API(M1) 테스트.
 *
 * 테스트 전용 창고(WH-HQ-905, WH-BR-905)에 이력을 SQL로 직접 넣는다. 기록 시각을 정해서 넣어야
 * 기간, 정렬, 한국 날짜 경계를 검증할 수 있기 때문이다.
 * 이력 (한국 시간)
 *   ① 03-01 09:00  HQ  A  +100  ADJUST    INITIAL-STOCK
 *   ② 03-10 10:00  HQ  A   -10  OUTBOUND  SO-M1-001
 *   ③ 03-12 14:00  BR  A   +10  INBOUND   SO-M1-001  (②가 지점에 도착)
 *   ④ 03-31 23:30  HQ  B   +50  INBOUND   PO-M1-001
 *   ⑤ 04-01 00:30  HQ  A    -5  OUTBOUND  SO-M1-002  (UTC로는 03-31 15:30 -> 한국 날짜로는 04-01)
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
class MovementControllerTest {

    private static final String URL = "/api/inventory/movements";
    private static final String HQ = "WH-HQ-905";
    private static final String BRANCH = "WH-BR-905";
    private static final String MARCH_TO_APRIL = "&from=2026-03-01&to=2026-04-30";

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

        warehouseRepository.save(Warehouse.create(HQ, "이력조회 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "이력조회 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        // 이력은 FK로 재고 행(창고, sku)이 있어야 한다
        insertStock(HQ, "TEST-PART-A");
        insertStock(HQ, "TEST-PART-B");
        insertStock(HQ, "TEST-PART-C");
        insertStock(BRANCH, "TEST-PART-A");

        insertMovement(HQ, "TEST-PART-A", 100, "ADJUST", "INITIAL-STOCK", "SYSTEM", kst("2026-03-01T09:00"));
        insertMovement(HQ, "TEST-PART-A", -10, "OUTBOUND", "SO-M1-001", "HQ001", kst("2026-03-10T10:00"));
        insertMovement(BRANCH, "TEST-PART-A", 10, "INBOUND", "SO-M1-001", "BR001", kst("2026-03-12T14:00"));
        insertMovement(HQ, "TEST-PART-B", 50, "INBOUND", "PO-M1-001", "HQ002", kst("2026-03-31T23:30"));
        insertMovement(HQ, "TEST-PART-A", -5, "OUTBOUND", "SO-M1-002", "HQ001", kst("2026-04-01T00:30"));
    }

    @Test
    @DisplayName("창고로 필터링하면 그 창고의 이력이 최신순으로 조회되고, 누가/언제/무엇을/왜가 내려온다")
    void getMovementsByWarehouse() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(4))                // ①②④⑤
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))   // ⑤ 가장 최근
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.content[0].movementType").value("OUTBOUND"))
                .andExpect(jsonPath("$.data.content[0].quantityChange").value(-5))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))
                .andExpect(jsonPath("$.data.content[0].performedBy").value("HQ001"))
                .andExpect(jsonPath("$.data.content[0].createdAt").value("2026-04-01T00:30:00+09:00"))  // 한국 시간
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("PO-M1-001"))     // ④
                .andExpect(jsonPath("$.data.content[3].movementType").value("ADJUST"));      // ① 가장 오래됨
    }

    @Test
    @DisplayName("부품 코드는 정확히 일치로 찾고, 여러 창고의 이력이 함께 나온다 (KPI: 임의 부품의 기간 이력)")
    void searchBySku() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART-A" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4))   // ①②③⑤ (본사 + 지점)
                .andExpect(jsonPath("$.data.content[1].warehouseCode").value(BRANCH));  // ③

        // 부분 일치는 하지 않는다
        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @DisplayName("이동 사유, 출처 번호로 필터링한다 (출처 번호로는 한 주문의 출고와 지점 입고를 함께 본다)")
    void filterByTypeAndReferenceNo() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&movementTypes=OUTBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))   // ②⑤
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("SO-M1-001"));

        getMovements(Role.HQ_STAFF, "HQ", "?referenceNo=SO-M1-001" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))   // ③②
                .andExpect(jsonPath("$.data.content[0].movementType").value("INBOUND"))
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH))
                .andExpect(jsonPath("$.data.content[1].movementType").value("OUTBOUND"))
                .andExpect(jsonPath("$.data.content[1].warehouseCode").value(HQ));
    }

    @Test
    @DisplayName("기간은 한국 날짜로 해석하고 종료일을 포함한다 (UTC로 같은 날이어도 한국 날짜가 다르면 나뉜다)")
    void periodUsesKoreanDate() throws Exception {
        // ④ 03-31 23:30, ⑤ 04-01 00:30 (한국 시간). 둘 다 UTC로는 03-31
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2026-03-31&to=2026-03-31")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("PO-M1-001"));   // ④

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2026-04-01&to=2026-04-01")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"));   // ⑤

    }

    @Test
    @DisplayName("조회 기간은 시작일, 종료일을 포함해 최대 365일 (366일이면 400)")
    void periodIsAtMost365Days() throws Exception {
        // 2025-05-01 ~ 2026-04-30: 양 끝 포함 365일 -> 통과
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2025-05-01&to=2026-04-30")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4));

        // 2025-04-30 ~ 2026-04-30: 366일, 리뷰에서 재현한 2025-01-01 ~ 2026-12-15 -> 400
        for (String period : new String[]{"&from=2025-04-30&to=2026-04-30", "&from=2025-01-01&to=2026-12-15"}) {
            getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + period)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Test
    @DisplayName("기간을 보내지 않으면 최근 6개월만 조회한다")
    void defaultPeriodIsRecentSixMonths() throws Exception {
        // 실행 날짜와 관계없이 성립하도록 지금을 기준으로 넣는다
        OffsetDateTime now = OffsetDateTime.now(TimeZones.KST);
        insertMovement(HQ, "TEST-PART-C", 1, "ADJUST", "ADJ-OLD", "HQ001", now.minusMonths(7));
        insertMovement(HQ, "TEST-PART-C", 2, "ADJUST", "ADJ-RECENT", "HQ001", now.minusDays(1));

        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART-C")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("ADJ-RECENT"));
    }

    @Test
    @DisplayName("이동 유형을 여러 개 고르면 그 유형들의 이력이 모두 나온다 (파라미터 반복, 쉼표 구분 모두 가능)")
    void multipleMovementTypes() throws Exception {
        // 본사 창고: 입고 1건(④), 출고 2건(②⑤)
        for (String types : new String[]{"&movementTypes=INBOUND&movementTypes=OUTBOUND", "&movementTypes=INBOUND,OUTBOUND"}) {
            getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + types + MARCH_TO_APRIL)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(3))
                    .andExpect(jsonPath("$.data.content.length()").value(3))
                    .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))   // ⑤
                    .andExpect(jsonPath("$.data.content[1].referenceNo").value("PO-M1-001"))   // ④
                    .andExpect(jsonPath("$.data.content[2].referenceNo").value("SO-M1-001"));  // ②
        }
    }

    @Test
    @DisplayName("창고를 여러 개 고르면 그 창고들의 이력이 함께 나온다 (쉼표 구분, 파라미터 반복 모두 가능)")
    void multipleWarehouses() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "," + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(5));   // ①~⑤ 전부

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + BRANCH + "&warehouseCodes=" + HQ
                + "&movementTypes=INBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))    // ④③
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("PO-M1-001"))
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("SO-M1-001"));
    }

    @Test
    @DisplayName("번호 붙은 파라미터(warehouseCodes[0]=...)도 목록으로 받는다. 빈 자리가 있으면 400 (리뷰: 500 재현)")
    void indexedListParameters() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[0]=" + HQ + "&movementTypes[0]=OUTBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));   // ②⑤

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[0]=" + HQ + "&warehouseCodes[1]=" + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(5));

        // 0번이 빠지면 Spring이 그 자리를 null로 채운다 -> 400 (예전에는 NPE로 500)
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[1]=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("지점 사용자는 자기 창고 이력만 조회되고, 다른 창고가 하나라도 있으면 403 FORBIDDEN")
    void branchUserSeesOwnWarehouseOnly() throws Exception {
        // 창고를 보내지 않아도 자기 창고로 고정된다
        getMovements(Role.BRANCH_STAFF, BRANCH, "?sku=TEST-PART-A" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))   // ③만 (본사 이력 ①②⑤는 안 보임)
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH));

        // 자기 창고를 직접 보내도 된다
        getMovements(Role.BRANCH_STAFF, BRANCH, "?warehouseCodes=" + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        getMovements(Role.BRANCH_MANAGER, BRANCH, "?warehouseCodes=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        getMovements(Role.BRANCH_MANAGER, BRANCH, "?warehouseCodes=" + BRANCH + "," + HQ + MARCH_TO_APRIL)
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
        String[] queries = {
                "?from=2026-05-01&to=2026-04-30",   // 시작일 > 종료일
                "?from=2026-13-01",                 // 없는 날짜
                "?from=2026/04/01",                 // 형식 오류
                "?from=-0001-01-01",                // 0001-01-01 이전
                "?to=+10000-01-01",                 // 9999-12-31 이후
                "?to=-999999999-01-01",             // 시작일 기본값(6개월 전)을 계산할 수 없는 날짜
                "?movementTypes=XX",                // 없는 유형
                "?movementTypes=INBOUND,XX",        // 하나라도 없는 유형
                "?movementTypes[1]=INBOUND",        // 0번 자리가 비어 있다 (Spring이 null로 채움)
                "?page=-1", "?size=0", "?size=101",
                "?page=107374183&size=20"           // page * size > 2147483647
        };
        for (String query : queries) {
            getMovements(Role.HQ_STAFF, "HQ", query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    // ===== 도우미 =====

    private ResultActions getMovements(Role role, String tenancyCode, String query) throws Exception {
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

    // "2026-03-01T09:00" -> 한국 시간 시각
    private static OffsetDateTime kst(String localDateTime) {
        return OffsetDateTime.parse(localDateTime + ":00+09:00");
    }

    private void insertStock(String warehouseCode, String sku) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 0, 0, 0)
                """, sku, warehouseCode);
    }

    // 이력 직접 생성 (기록 시각을 정해서 넣기 위해 SQL로)
    private void insertMovement(String warehouseCode, String sku, int quantityChange, String movementType,
                                String referenceNo, String performedBy, OffsetDateTime createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, sku, warehouseCode, quantityChange, movementType, referenceNo, performedBy, createdAt);
    }
}
