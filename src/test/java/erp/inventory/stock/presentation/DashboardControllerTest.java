package erp.inventory.stock.presentation;

import com.jayway.jsonpath.JsonPath;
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
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 대시보드 재고 KPI API 테스트.
 * 범위가 항상 전사라서 시드 데이터와 함께 세어진다 -> 부족, 재고 없음, 조정은 테스트 데이터를 넣기 전과 후의 "차이"로 검증한다.
 * 총 SKU는 Item(가짜)의 활성 부품 수를 그대로 쓰므로 정확한 값으로 검증한다.
 */
@SpringBootTest
@Transactional  // 각 테스트가 끝나면 롤백
class DashboardControllerTest {

    private static final String URL = "/api/inventory/dashboard/kpi";
    private static final String HQ = "WH-HQ-906";
    private static final String BRANCH = "WH-BR-906";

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

        // Item의 활성 부품 수 (대시보드는 건수만 요청한다)
        given(itemClient.countActive()).willReturn(3L);
        // 재고 조회 화면 KPI 비교용 (그 API는 부품 목록을 받는다)
        given(itemClient.findAll()).willReturn(List.of(
                new ItemInfo("TEST-DASH-A", "테스트 부품 A", "테스트", true),
                new ItemInfo("TEST-DASH-B", "테스트 부품 B", "테스트", true)));

        warehouseRepository.save(Warehouse.create(HQ, "대시보드 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "대시보드 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();
    }

    @Test
    @DisplayName("총 SKU는 Item에 활성 부품 수만 한 번 요청한 값이다 (목록을 페이지마다 읽지 않는다)")
    void totalSkuCountIsActiveItemCount() throws Exception {
        insertStock(HQ, "TEST-DASH-A", 10, 0);  // 재고 행과는 상관없다

        getKpi(Role.HQ_STAFF)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalSkuCount").value(3));
        verify(itemClient, times(1)).countActive();
        verify(itemClient, never()).findAll();
    }

    @Test
    @DisplayName("활성 부품이 0개면 총 SKU는 null이 아니라 0이다")
    void zeroActiveItems() throws Exception {
        given(itemClient.countActive()).willReturn(0L);

        getKpi(Role.HQ_STAFF)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSkuCount").value(0));
    }

    @Test
    @DisplayName("부족, 무재고는 품번 수다: 같은 품번이 두 창고에서 같은 상태여도 1개, 창고마다 상태가 다르면 각 카드에 1개씩")
    void countsDistinctSkusPerStatus() throws Exception {
        long[] before = kpiValues(Role.HQ_STAFF);

        insertStock(HQ, "TEST-DASH-A", 10, 50);      // A 부족
        insertStock(BRANCH, "TEST-DASH-A", 5, 50);   // A 부족 (다른 창고) -> 부족 카드는 A 1개
        insertStock(HQ, "TEST-DASH-B", 0, 50);       // B 무재고
        insertStock(BRANCH, "TEST-DASH-B", 0, 50);   // B 무재고 (다른 창고) -> 무재고 카드는 B 1개
        insertStock(HQ, "TEST-DASH-C", 10, 50);      // C 부족
        insertStock(BRANCH, "TEST-DASH-C", 0, 50);   // C 무재고 -> 부족, 무재고 카드에 C가 1개씩

        long[] after = kpiValues(Role.HQ_STAFF);
        assertThat(after[0] - before[0]).isEqualTo(2);  // 부족: A, C
        assertThat(after[1] - before[1]).isEqualTo(2);  // 무재고: B, C
    }

    @Test
    @DisplayName("부족, 무재고는 전사 재고 행 수, 최근 7일 조정은 전사 조정 건수로 센다")
    void countsAllWarehouses() throws Exception {
        long[] before = kpiValues(Role.ADMIN);

        insertStock(HQ, "TEST-DASH-A", 10, 50);      // 부족(WARN)
        insertStock(BRANCH, "TEST-DASH-B", 5, 50);   // 부족(WARN), 지점 창고도 센다
        insertStock(BRANCH, "TEST-DASH-A", 0, 50);   // 무재고(GONE)
        insertMovement(BRANCH, "TEST-DASH-B", "ADJUST", "ADJ-DASH-1", Instant.now().minus(Duration.ofHours(1)));
        insertMovement(BRANCH, "TEST-DASH-B", "INBOUND", "PO-DASH-1", Instant.now().minus(Duration.ofHours(1)));  // 조정 아님

        long[] after = kpiValues(Role.ADMIN);
        assertThat(after[0] - before[0]).isEqualTo(2);
        assertThat(after[1] - before[1]).isEqualTo(1);
        assertThat(after[2] - before[2]).isEqualTo(1);
    }

    @Test
    @DisplayName("재고 조회 화면 KPI와 비교: 최근 7일 조정은 같고, 부족은 대시보드는 품번 수, 재고 조회 화면은 창고별 행 수다")
    void comparedWithStockScreenKpi() throws Exception {
        long[] dashboardBefore = kpiValues(Role.HQ_MANAGER);
        long[] stockScreenBefore = stockScreenValues();

        insertStock(HQ, "TEST-DASH-A", 10, 50);
        insertStock(BRANCH, "TEST-DASH-A", 10, 50);  // 같은 품번이 두 창고에서 부족
        insertMovement(HQ, "TEST-DASH-A", "ADJUST", "ADJ-DASH-1", Instant.now().minus(Duration.ofHours(1)));

        long[] dashboard = kpiValues(Role.HQ_MANAGER);
        long[] stockScreen = stockScreenValues();
        assertThat(dashboard[0] - dashboardBefore[0]).isEqualTo(1);        // 대시보드: 품번 A 1개
        assertThat(stockScreen[0] - stockScreenBefore[0]).isEqualTo(2);    // 재고 조회 화면: 창고별 행 2개
        assertThat(dashboard[2]).isEqualTo(stockScreen[2]);                // 최근 7일 조정은 같은 값
    }

    @Test
    @DisplayName("ADMIN, HQ_MANAGER, HQ_STAFF는 조회할 수 있고 지점 사용자는 403")
    void roles() throws Exception {
        for (Role role : List.of(Role.ADMIN, Role.HQ_MANAGER, Role.HQ_STAFF)) {
            getKpi(role).andExpect(status().isOk());
        }
        for (Role role : List.of(Role.BRANCH_MANAGER, Role.BRANCH_STAFF)) {
            mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token(role, BRANCH)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("토큰이 없으면 401")
    void unauthorized() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("Item 서비스 장애면 총 SKU만 null이고 나머지 카드는 정상 응답한다 (200)")
    void itemServiceUnavailable() throws Exception {
        long[] normal = kpiValues(Role.HQ_STAFF);
        given(itemClient.countActive()).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        getKpi(Role.HQ_STAFF)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSkuCount").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.lowStockCount").value(normal[0]))
                .andExpect(jsonPath("$.data.outOfStockCount").value(normal[1]))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(normal[2]));
    }

    @Test
    @DisplayName("Item 호출의 인증 오류(401)는 카드를 비우지 않고 그대로 401로 응답한다")
    void itemUnauthorizedPropagates() throws Exception {
        given(itemClient.countActive()).willThrow(new BusinessException(ErrorCode.UNAUTHORIZED));

        getKpi(Role.HQ_STAFF)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    // ===== 도우미 =====

    private ResultActions getKpi(Role role) throws Exception {
        return mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, token(role, "HQ")));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // [부족, 무재고, 최근 7일 조정]
    private long[] kpiValues(Role role) throws Exception {
        return values(body(getKpi(role)));
    }

    // 재고 조회 화면 KPI (HQ 사용자 = 전사) [부족, 무재고, 최근 7일 조정]
    private long[] stockScreenValues() throws Exception {
        return values(body(mockMvc.perform(get("/api/inventory/stocks/summary")
                .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_MANAGER, "HQ")))));
    }

    private static long[] values(String body) {
        return new long[]{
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
