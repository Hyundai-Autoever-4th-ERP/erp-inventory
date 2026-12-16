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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 대시보드 재고 KPI API 테스트.
 * 범위가 항상 전사라서 시드 데이터와 함께 세어진다 -> 부족, 재고 없음, 조정은 테스트 데이터를 넣기 전과 후의 "차이"로 검증한다.
 * 총 SKU는 Item(가짜)만 보고 세므로 정확한 값으로 검증한다.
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

        // 활성 부품: A, B, E (E는 재고 행이 없다). C는 비활성. A는 두 번 와도 1개로 센다
        given(itemClient.findAll()).willReturn(List.of(
                new ItemInfo("TEST-DASH-A", "테스트 부품 A", "테스트", true),
                new ItemInfo("TEST-DASH-A", "테스트 부품 A", "테스트", true),
                new ItemInfo("TEST-DASH-B", "테스트 부품 B", "테스트", true),
                new ItemInfo("TEST-DASH-C", "테스트 부품 C", "테스트", false),
                new ItemInfo("TEST-DASH-E", "테스트 부품 E", "테스트", true)));

        warehouseRepository.save(Warehouse.create(HQ, "대시보드 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "대시보드 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();
    }

    @Test
    @DisplayName("총 SKU는 재고 행과 상관없이 Item의 활성 부품 수다 (재고 없는 활성 부품 포함, 비활성 제외, 중복은 1개)")
    void totalSkuCountIsActiveItemCount() throws Exception {
        insertStock(HQ, "TEST-DASH-A", 10, 0);
        insertStock(BRANCH, "TEST-DASH-A", 10, 0);  // 같은 부품이 여러 창고에 있어도 1개
        insertStock(HQ, "TEST-DASH-C", 10, 0);      // 비활성 부품

        getKpi(Role.HQ_STAFF)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalSkuCount").value(3));  // A, B, E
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
    @DisplayName("부족, 무재고, 최근 7일 조정은 재고 조회 화면 KPI(HQ 사용자)와 같은 값이다 (카드 클릭 시 이동할 목록과 일치)")
    void sameAsStockScreenKpi() throws Exception {
        insertStock(HQ, "TEST-DASH-A", 10, 50);
        insertStock(BRANCH, "TEST-DASH-B", 0, 50);
        insertMovement(HQ, "TEST-DASH-A", "ADJUST", "ADJ-DASH-1", Instant.now().minus(Duration.ofHours(1)));

        String dashboard = body(getKpi(Role.HQ_MANAGER));
        String stockScreen = body(mockMvc.perform(get("/api/inventory/stocks/summary")
                .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_MANAGER, "HQ"))));
        for (String field : List.of("lowStockCount", "outOfStockCount", "recentAdjustmentCount")) {
            assertThat(JsonPath.<Number>read(dashboard, "$.data." + field).longValue())
                    .as(field)
                    .isEqualTo(JsonPath.<Number>read(stockScreen, "$.data." + field).longValue());
        }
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
        given(itemClient.findAll()).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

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
        given(itemClient.findAll()).willThrow(new BusinessException(ErrorCode.UNAUTHORIZED));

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
        String body = body(getKpi(role));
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
