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
import java.util.Optional;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 부품 상세 API(S3) 테스트.
 * 테스트 전용 창고 3곳(본사 1, 지점 2)과 테스트 전용 부품으로 검증한다. (시드 데이터의 부품과 겹치지 않는다)
 */
@SpringBootTest
@Transactional
public class ItemStockControllerTest {

    private static final String HQ = "WH-HQ-906";
    private static final String BRANCH = "WH-BR-906";
    private static final String OTHER_BRANCH = "WH-BR-907";

    // Item 등록 규칙상 품번에 /가 들어갈 수 있다 (쉼표만 안 된다)
    private static final String SLASH_SKU = "TEST-DETAIL/SLASH";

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

        ItemInfo itemA = new ItemInfo("TEST-DETAIL-A", "상세 테스트 부품 A", "제동", true);
        ItemInfo itemB = new ItemInfo("TEST-DETAIL-B", "상세 테스트 부품 B", "전장", false);  // 비활성
        ItemInfo slashItem = new ItemInfo(SLASH_SKU, "슬래시 품번 부품", "기타", true);
        given(itemClient.findAll()).willReturn(List.of(itemA, itemB, slashItem));  // 재고 목록용
        given(itemClient.findBySku("TEST-DETAIL-A")).willReturn(Optional.of(itemA));  // 상세용 (그 외 품번은 빈 Optional)
        given(itemClient.findBySku("TEST-DETAIL-B")).willReturn(Optional.of(itemB));
        given(itemClient.findBySku(SLASH_SKU)).willReturn(Optional.of(slashItem));

        warehouseRepository.save(Warehouse.create(HQ, "상세 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "상세 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.save(Warehouse.create(OTHER_BRANCH, "상세 테스트 다른 지점", WarehouseType.BRANCH, "부산", HQ));
        warehouseRepository.flush();

        // 부품 A: 본사와 지점에 있다
        insertStock(HQ, "TEST-DETAIL-A", 100, 30, 50);   // OK  (가용 70)
        insertStock(BRANCH, "TEST-DETAIL-A", 3, 0, 5);   // WARN (가용 3)
        // 부품 B: 다른 지점에만 있다 (비활성 부품)
        insertStock(OTHER_BRANCH, "TEST-DETAIL-B", 0, 0, 0);
    }

    @Test
    @DisplayName("HQ 사용자는 모든 창고의 재고를 창고 코드 순으로, 부품 정보와 합계를 함께 조회한다")
    void hqSeesAllWarehouses() throws Exception {
        getItemStocks(Role.HQ_STAFF, "HQ", "TEST-DETAIL-A")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.sku").value("TEST-DETAIL-A"))
                .andExpect(jsonPath("$.data.itemName").value("상세 테스트 부품 A"))
                .andExpect(jsonPath("$.data.category").value("제동"))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.totalCurrentStock").value(103))     // 100 + 3
                .andExpect(jsonPath("$.data.totalAvailableStock").value(73))    // 70 + 3
                .andExpect(jsonPath("$.data.warehouses.length()").value(2))
                .andExpect(jsonPath("$.data.warehouses[0].warehouseCode").value(BRANCH))  // WH-BR < WH-HQ
                .andExpect(jsonPath("$.data.warehouses[0].warehouseName").value("상세 테스트 지점"))
                .andExpect(jsonPath("$.data.warehouses[0].status").value("WARN"))
                .andExpect(jsonPath("$.data.warehouses[1].warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.warehouses[1].currentStock").value(100))
                .andExpect(jsonPath("$.data.warehouses[1].reservedStock").value(30))
                .andExpect(jsonPath("$.data.warehouses[1].availableStock").value(70))
                .andExpect(jsonPath("$.data.warehouses[1].safetyStock").value(50))
                .andExpect(jsonPath("$.data.warehouses[1].status").value("OK"))
                .andExpect(jsonPath("$.data.recentMovements.length()").value(0));  // 이력 없음 -> 빈 목록

        // Item에는 그 품번 하나만 조회한다 (전체 목록을 받지 않는다)
        verify(itemClient).findBySku("TEST-DETAIL-A");
        verify(itemClient, never()).findAll();
    }

    @Test
    @DisplayName("/가 들어간 품번도 재고 목록에서 찾고, 그 품번으로 상세까지 조회한다")
    void skuWithSlash() throws Exception {
        insertStock(HQ, SLASH_SKU, 8, 0, 2);

        // 1. 재고 목록: 품번 검색으로 찾는다
        mockMvc.perform(get("/api/inventory/stocks")
                        .param("keyword", SLASH_SKU)
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].sku").value(SLASH_SKU));

        // 2. 목록의 품번 그대로 상세 조회 (쿼리 파라미터라 /가 경로를 나누지 않는다)
        getItemStocks(Role.HQ_STAFF, "HQ", SLASH_SKU)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value(SLASH_SKU))
                .andExpect(jsonPath("$.data.itemName").value("슬래시 품번 부품"))
                .andExpect(jsonPath("$.data.totalCurrentStock").value(8));
    }

    @Test
    @DisplayName("sku 파라미터가 없으면 400 INVALID_INPUT_VALUE")
    void missingSku() throws Exception {
        mockMvc.perform(get("/api/inventory/items/stocks")
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("최근 이동은 최신순 5건이고, 같은 시각이면 나중에 저장된 이력이 먼저다 (일시는 한국 시간)")
    void recentMovementsLatestFive() throws Exception {
        insertMovement(HQ, "TEST-DETAIL-A", 10, "INBOUND", "PO-D-1", "2026-12-01T00:00:00Z");
        insertMovement(HQ, "TEST-DETAIL-A", -2, "OUTBOUND", "SO-D-1", "2026-12-02T00:00:00Z");
        insertMovement(BRANCH, "TEST-DETAIL-A", 3, "ADJUST", "ADJ-D-1", "2026-12-03T00:00:00Z");
        insertMovement(HQ, "TEST-DETAIL-A", -1, "ADJUST", "ADJ-D-2", "2026-12-04T00:00:00Z");
        insertMovement(HQ, "TEST-DETAIL-A", 5, "INBOUND", "PO-D-2", "2026-12-05T00:00:00Z");
        insertMovement(HQ, "TEST-DETAIL-A", 7, "INBOUND", "PO-D-3", "2026-12-06T03:00:00Z");   // 같은 시각, 먼저 저장
        insertMovement(HQ, "TEST-DETAIL-A", -4, "OUTBOUND", "SO-D-2", "2026-12-06T03:00:00Z"); // 같은 시각, 나중 저장

        getItemStocks(Role.ADMIN, "HQ", "TEST-DETAIL-A")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recentMovements.length()").value(5))
                .andExpect(jsonPath("$.data.recentMovements[0].referenceNo").value("SO-D-2"))
                .andExpect(jsonPath("$.data.recentMovements[0].createdAt").value("2026-12-06T12:00:00+09:00"))
                .andExpect(jsonPath("$.data.recentMovements[0].warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.recentMovements[0].movementType").value("OUTBOUND"))
                .andExpect(jsonPath("$.data.recentMovements[0].quantityChange").value(-4))
                .andExpect(jsonPath("$.data.recentMovements[0].performedBy").value("TEST001"))
                .andExpect(jsonPath("$.data.recentMovements[0].performedByName").value("김담당"))
                .andExpect(jsonPath("$.data.recentMovements[1].referenceNo").value("PO-D-3"))
                .andExpect(jsonPath("$.data.recentMovements[4].referenceNo").value("ADJ-D-1"));  // 가장 오래된 2건은 빠진다
    }

    @Test
    @DisplayName("지점 사용자는 자기 창고의 재고와 이동 이력만 조회한다")
    void branchSeesOwnWarehouseOnly() throws Exception {
        insertMovement(HQ, "TEST-DETAIL-A", 10, "INBOUND", "PO-D-1", "2026-12-05T00:00:00Z");      // 본사 이력
        insertMovement(BRANCH, "TEST-DETAIL-A", 3, "ADJUST", "ADJ-D-1", "2026-12-01T00:00:00Z");   // 지점 이력

        getItemStocks(Role.BRANCH_STAFF, BRANCH, "TEST-DETAIL-A")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouses.length()").value(1))
                .andExpect(jsonPath("$.data.warehouses[0].warehouseCode").value(BRANCH))
                .andExpect(jsonPath("$.data.totalCurrentStock").value(3))
                .andExpect(jsonPath("$.data.recentMovements.length()").value(1))
                .andExpect(jsonPath("$.data.recentMovements[0].referenceNo").value("ADJ-D-1"));
    }

    @Test
    @DisplayName("조회 범위 안에 재고가 없으면 404 STOCK_NOT_FOUND (다른 지점에만 있는 부품도 403이 아니라 404)")
    void notFound() throws Exception {
        // 지점 사용자가 다른 지점에만 있는 부품을 직접 요청 -> 있는지조차 알 수 없게 404
        getItemStocks(Role.BRANCH_MANAGER, BRANCH, "TEST-DETAIL-B")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));

        // 어느 창고에도 없는 부품
        getItemStocks(Role.HQ_MANAGER, "HQ", "TEST-NO-SUCH-PART")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
    }

    @Test
    @DisplayName("비활성 부품은 active false, Item에 없는 부품은 이름과 분류가 null이고 active false")
    void inactiveOrUnknownItem() throws Exception {
        getItemStocks(Role.HQ_STAFF, "HQ", "TEST-DETAIL-B")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemName").value("상세 테스트 부품 B"))
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.warehouses[0].status").value("GONE"));

        insertStock(HQ, "TEST-DETAIL-UNKNOWN", 1, 0, 0);
        getItemStocks(Role.HQ_STAFF, "HQ", "TEST-DETAIL-UNKNOWN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemName").doesNotExist())
                .andExpect(jsonPath("$.data.category").doesNotExist())
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    @DisplayName("Item 서비스 장애면 503 ITEM_SERVICE_UNAVAILABLE")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findBySku("TEST-DETAIL-A")).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        getItemStocks(Role.HQ_STAFF, "HQ", "TEST-DETAIL-A")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("토큰이 없으면 401 UNAUTHORIZED")
    void unauthorized() throws Exception {
        mockMvc.perform(get("/api/inventory/items/stocks").param("sku", "TEST-DETAIL-A"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }


    // ===== 도우미 =====

    private ResultActions getItemStocks(Role role, String tenancyCode, String sku) throws Exception {
        return mockMvc.perform(get("/api/inventory/items/stocks")
                .param("sku", sku)
                .header(HttpHeaders.AUTHORIZATION, token(role, tenancyCode)));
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

    private void insertStock(String warehouseCode, String sku, int current, int reserved, int safety) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, ?, ?)
                """, sku, warehouseCode, current, reserved, safety);
    }

    // 이력은 저장 순서대로 id가 커진다 (같은 시각이면 id로 순서를 정하는지 확인하는 데 쓴다)
    private void insertMovement(String warehouseCode, String sku, int quantityChange,
                                String movementType, String referenceNo, String createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, performed_by_name, created_at)
                VALUES (?, ?, ?, ?, ?, 'TEST001', '김담당', ?)
                """, sku, warehouseCode, quantityChange, movementType, referenceNo, Timestamp.from(Instant.parse(createdAt)));
    }
}