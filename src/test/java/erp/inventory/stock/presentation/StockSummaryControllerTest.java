package erp.inventory.stock.presentation;

import com.jayway.jsonpath.JsonPath;
import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 KPI API 테스트.
 *
 * 지점: 테스트 전용 지점 창고(WH-BR-905)로 고정되므로 건수를 정확히 비교한다.
 * HQ  : 전사 합계라서 시드 데이터(801행)와 로컬 데이터가 함께 세어진다.
 *       -> 테스트 데이터를 넣기 전과 후의 "차이"로 검증한다.
 */
@SpringBootTest
@Transactional
public class StockSummaryControllerTest {

    private static final String URL = "/api/inventory/stocks/summary";
    private static final String HQ = "WH-HQ-905";
    private static final String BRANCH = "WH-BR-905";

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

        // 부품: A, B는 활성, C는 비활성. D는 Item에 없는 부품 (총 SKU에 들어가지 않는다)
        given(itemClient.findAll()).willReturn(List.of(
                new ItemInfo("TEST-KPI-A", "테스트 부품 A", "테스트", true),
                new ItemInfo("TEST-KPI-B", "테스트 부품 B", "테스트", true),
                new ItemInfo("TEST-KPI-C", "테스트 부품 C", "테스트", false)));

        warehouseRepository.save(Warehouse.create(HQ, "KPI 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "KPI 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();
    }

    @Test
    @DisplayName("지점 사용자는 자기 창고 기준: 활성 부품 수, 부족(WARN) 행 수, 재고 없음(GONE) 행 수, 최근 7일 조정 건수")
    void branchSummary() throws Exception {
        insertStock(BRANCH, "TEST-KPI-A", 100, 50);  // OK
        insertStock(BRANCH, "TEST-KPI-B", 10, 50);   // WARN
        insertStock(BRANCH, "TEST-KPI-C", 0, 50);    // GONE (비활성 부품 -> 총 SKU에서는 빠지고, 재고 없음에는 들어간다)
        insertStock(BRANCH, "TEST-KPI-D", 0, 0);     // GONE (Item에 없는 부품)
        insertStock(HQ, "TEST-KPI-B", 0, 50);        // 다른 창고 -> 지점 KPI에 들어가지 않는다

        Instant now = Instant.now();
        insertMovement(BRANCH, "TEST-KPI-B", "ADJUST", "ADJ-KPI-1", now.minus(Duration.ofHours(1)));
        insertMovement(HQ, "TEST-KPI-B", "ADJUST", "ADJ-KPI-2", now.minus(Duration.ofHours(1)));  // 다른 창고

        getSummary(Role.BRANCH_STAFF, BRANCH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalSkuCount").value(2))          // A, B
                .andExpect(jsonPath("$.data.lowStockCount").value(1))          // B
                .andExpect(jsonPath("$.data.outOfStockCount").value(2))        // C, D
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(1));
    }

    @Test
    @DisplayName("데이터가 없으면 모든 값이 0이다 (숨기지 않고 0으로 내려준다)")
    void emptyBranch() throws Exception {
        getSummary(Role.BRANCH_MANAGER, BRANCH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSkuCount").value(0))
                .andExpect(jsonPath("$.data.lowStockCount").value(0))
                .andExpect(jsonPath("$.data.outOfStockCount").value(0))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(0));
    }

    @Test
    @DisplayName("HQ 사용자는 전사 합계: 여러 창고의 같은 부품은 총 SKU에서 1개, 부족, 재고 없음은 창고별 행으로 센다")
    void hqSummaryCountsAllWarehouses() throws Exception {
        long[] before = summaryValues(Role.HQ_STAFF);

        insertStock(HQ, "TEST-KPI-A", 10, 50);       // WARN
        insertStock(BRANCH, "TEST-KPI-A", 0, 50);    // GONE (같은 부품 A -> 총 SKU는 1만 늘어난다)
        insertStock(BRANCH, "TEST-KPI-B", 5, 50);    // WARN

        long[] after = summaryValues(Role.HQ_STAFF);
        assertThat(after[0] - before[0]).isEqualTo(2);  // 총 SKU: A, B
        assertThat(after[1] - before[1]).isEqualTo(2);  // 부족: HQ의 A, 지점의 B
        assertThat(after[2] - before[2]).isEqualTo(1);  // 재고 없음: 지점의 A
    }

    @Test
    @DisplayName("최근 7일 조정: 한국 시간 6일 전 0시부터 조회 시각까지 센다. 그 이전, 미래 시각, 조정이 아닌 이력, 초기 재고 등록은 제외")
    void recentAdjustmentPeriod() throws Exception {
        insertStock(HQ, "TEST-KPI-A", 10, 0);  // 이력은 재고 행이 있어야 넣을 수 있다 (FK)
        long before = summaryValues(Role.ADMIN)[3];

        Instant from = LocalDate.now(TimeZones.KST).minusDays(6).atStartOfDay(TimeZones.KST).toInstant();
        insertMovement(HQ, "TEST-KPI-A", "ADJUST", "ADJ-KPI-1", from);                         // 경계: 포함
        insertMovement(HQ, "TEST-KPI-A", "ADJUST", "ADJ-KPI-2", Instant.now());                // 포함
        insertMovement(HQ, "TEST-KPI-A", "ADJUST", "ADJ-KPI-3", from.minusSeconds(1));         // 기간 전
        insertMovement(HQ, "TEST-KPI-A", "ADJUST", "ADJ-KPI-4", Instant.now().plus(Duration.ofDays(1)));  // 미래(내일)
        insertMovement(HQ, "TEST-KPI-A", "INBOUND", "PO-KPI-1", Instant.now());                // 조정 아님
        insertMovement(HQ, "TEST-KPI-A", "ADJUST", "INITIAL-STOCK", Instant.now());            // 초기 재고 등록

        assertThat(summaryValues(Role.ADMIN)[3] - before).isEqualTo(2);
    }

    @Test
    @DisplayName("Item 서비스 장애면 503 ITEM_SERVICE_UNAVAILABLE (화면은 카드 4개 모두 \"-\")")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findAll()).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        getSummary(Role.HQ_STAFF, "HQ")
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


    // ===== 도우미 =====

    private ResultActions getSummary(Role role, String tenancyCode) throws Exception {
        return mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token(role, tenancyCode)));
    }

    // HQ 사용자의 KPI 4개 값 [총 SKU, 부족, 재고 없음, 최근 7일 조정]
    private long[] summaryValues(Role role) throws Exception {
        String body = getSummary(role, "HQ")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new long[]{
                JsonPath.<Number>read(body, "$.data.totalSkuCount").longValue(),
                JsonPath.<Number>read(body, "$.data.lowStockCount").longValue(),
                JsonPath.<Number>read(body, "$.data.outOfStockCount").longValue(),
                JsonPath.<Number>read(body, "$.data.recentAdjustmentCount").longValue()
        };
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

    private void insertStock(String warehouseCode, String sku, int current, int safety) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, 0, ?)
                """, sku, warehouseCode, current, safety);
    }

    private void insertMovement(String warehouseCode, String sku, String movementType,
                                String referenceNo, Instant createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES (?, ?, 1, ?, ?, 'TEST001', ?)
                """, sku, warehouseCode, movementType, referenceNo, Timestamp.from(createdAt));
    }
}
