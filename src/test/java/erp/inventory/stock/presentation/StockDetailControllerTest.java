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
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 단건 API(S2) 테스트.
 * 테스트 전용 창고(본사 WH-HQ-913, 그 창고에서 공급받는 지점 WH-BR-913)에 재고와 이력을 SQL로 넣는다.
 *   HQ / TEST-DETAIL-A: 현재고 10, 예약 4, 안전재고 5, 위치 A-1-01 -> 정상(OK)
 *     이력: 조정 2026-03-05 10:00(최근 조정일), 그 뒤 입고(조정 아님), 초기 재고(제외 대상)
 *   BRANCH / TEST-DETAIL-A: 현재고 0 -> 재고 없음(GONE), 이력 없음
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
class StockDetailControllerTest {

    private static final String URL = "/api/inventory/stocks/";
    private static final String HQ = "WH-HQ-913";
    private static final String BRANCH = "WH-BR-913";
    private static final String PART = "TEST-DETAIL-A";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;
    private Long hqStockId;
    private Long branchStockId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        given(itemClient.findBySku(PART)).willReturn(Optional.of(new ItemInfo(PART, "단건 테스트 부품", "기타", true)));

        warehouseRepository.save(Warehouse.create(HQ, "단건 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "단건 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 먼저 DB에 반영

        hqStockId = insertStock(HQ, PART, 10, 4, 5, "A-1-01");
        branchStockId = insertStock(BRANCH, PART, 0, 0, 0, null);
        insertMovement(HQ, -90, "ADJUST", "ADJ-DETAIL-001", "2026-03-05T10:00:00+09:00");
        insertMovement(HQ, 5, "INBOUND", "PO-DETAIL-001", "2026-03-06T10:00:00+09:00");     // 조정이 아님
        // 초기 재고는 최근 조정일에서 제외. 일부러 조정보다 나중 시각으로 넣는다 (제외하지 않으면 이 시각이 나와 테스트가 실패)
        insertMovement(HQ, 100, "ADJUST", "INITIAL-STOCK", "2026-03-07T09:00:00+09:00");
    }

    @Test
    @DisplayName("재고 id로 한 행을 조회한다: 부품명, 창고명, 수량, 상태, 최근 조정일(초기 재고, 입고 제외)")
    void getStock() throws Exception {
        request(Role.HQ_STAFF, "HQ", hqStockId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(hqStockId))
                .andExpect(jsonPath("$.data.sku").value(PART))
                .andExpect(jsonPath("$.data.itemName").value("단건 테스트 부품"))
                .andExpect(jsonPath("$.data.warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.warehouseName").value("단건 테스트 본사"))
                .andExpect(jsonPath("$.data.currentStock").value(10))
                .andExpect(jsonPath("$.data.reservedStock").value(4))
                .andExpect(jsonPath("$.data.availableStock").value(6))
                .andExpect(jsonPath("$.data.safetyStock").value(5))
                .andExpect(jsonPath("$.data.location").value("A-1-01"))
                .andExpect(jsonPath("$.data.status").value("OK"))
                .andExpect(jsonPath("$.data.lastAdjustedAt").value("2026-03-05T10:00:00+09:00"));
    }

    @Test
    @DisplayName("응답은 재고 목록(S1)의 같은 행과 같다")
    void sameAsListRow() throws Exception {
        given(itemClient.findAll()).willReturn(List.of(new ItemInfo(PART, "단건 테스트 부품", "기타", true)));
        String list = mockMvc.perform(get("/api/inventory/stocks?warehouseCodes=" + HQ)
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String detail = request(Role.HQ_STAFF, "HQ", hqStockId)
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> listRow = JsonPath.read(list, "$.data.content[0]");
        Map<String, Object> detailRow = JsonPath.read(detail, "$.data");
        assertThat(detailRow).isEqualTo(listRow);
    }

    @Test
    @DisplayName("조정 이력이 없으면 lastAdjustedAt은 null, Item에 없는 부품이면 itemName은 null")
    void nullableFields() throws Exception {
        given(itemClient.findBySku(PART)).willReturn(Optional.empty());

        request(Role.HQ_MANAGER, "HQ", branchStockId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemName").doesNotExist())
                .andExpect(jsonPath("$.data.status").value("GONE"))
                .andExpect(jsonPath("$.data.location").doesNotExist())
                .andExpect(jsonPath("$.data.lastAdjustedAt").doesNotExist());
    }

    @Test
    @DisplayName("지점 사용자는 자기 창고 재고만: 자기 창고 200, 다른 창고 403 (Item은 부르지 않는다)")
    void branchScope() throws Exception {
        request(Role.BRANCH_STAFF, BRANCH, branchStockId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCode").value(BRANCH));

        given(itemClient.findBySku(anyString())).willThrow(new AssertionError("Item을 부르면 안 된다"));
        request(Role.BRANCH_MANAGER, BRANCH, hqStockId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("없는 id는 404, 숫자가 아닌 id는 400, 토큰이 없으면 401")
    void errors() throws Exception {
        Long missingId = jdbcTemplate.queryForObject("SELECT coalesce(max(id), 0) + 1000 FROM stocks", Long.class);
        request(Role.HQ_STAFF, "HQ", missingId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));

        mockMvc.perform(get(URL + "abc").header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_TYPE_VALUE"));

        mockMvc.perform(get(URL + hqStockId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        verify(itemClient, never()).findBySku(anyString());  // 404, 400, 401에서는 Item을 부르지 않는다
    }

    @Test
    @DisplayName("재고 KPI(/summary)는 단건 주소({stockId})로 가지 않는다")
    void summaryIsNotStockId() throws Exception {
        given(itemClient.findAll()).willReturn(List.of());
        mockMvc.perform(get(URL + "summary").header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lowStockCount").exists());
    }

    @Test
    @DisplayName("Item 서비스 장애면 503")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findBySku(PART)).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));
        request(Role.HQ_STAFF, "HQ", hqStockId)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
    }

    // ===== 도우미 =====

    private ResultActions request(Role role, String tenancyCode, Long stockId) throws Exception {
        return mockMvc.perform(get(URL + stockId).header(HttpHeaders.AUTHORIZATION, token(role, tenancyCode)));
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

    // 재고 행을 넣고 만들어진 id를 돌려준다
    private Long insertStock(String warehouseCode, String sku, int current, int reserved, int safety, String location) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock, location)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, sku, warehouseCode, current, reserved, safety, location);
    }

    private void insertMovement(String warehouseCode, int quantityChange, String movementType, String referenceNo,
                                String createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES (?, ?, ?, ?, ?, 'HQ001', ?)
                """, PART, warehouseCode, quantityChange, movementType, referenceNo, OffsetDateTime.parse(createdAt));
    }
}
