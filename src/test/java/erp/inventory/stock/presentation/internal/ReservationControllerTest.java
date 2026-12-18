package erp.inventory.stock.presentation.internal;

import com.jayway.jsonpath.JsonPath;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 예약 API(I3 예약, I4 확정, I5 해제)를 HTTP 요청/응답 수준에서 검증한다.
 * 테스트 전용 본사 창고(WH-HQ-908)와 재고를 만들어 쓰고, @Transactional로 끝나면 롤백한다.
 */
@SpringBootTest
@Transactional
public class ReservationControllerTest {

    private static final String URL = "/internal/inventory/reservations";
    private static final String WH = "WH-HQ-908";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private WarehouseRepository warehouseRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        warehouseRepository.saveAndFlush(Warehouse.create(WH, "예약 테스트 본사", WarehouseType.HQ, "서울", null));
        insertStock("PART-A", 10, 0);  // 가용 10
        insertStock("PART-B", 10, 8);  // 가용 2 (8개는 기존 주문이 예약)
    }


    // ===== I3 예약 =====

    @Test
    @DisplayName("예약하면 201과 함께 예약 재고만 늘고, 현재고와 이동 이력은 그대로다")
    void reserve() throws Exception {
        reserve("""
                {"referenceNo": "SO-RSV-001", "warehouseCode": "WH-HQ-908", "performedBy": "HQ001",
                 "items": [{"sku": "PART-B", "quantity": 2}, {"sku": "PART-A", "quantity": 4}]}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reservationId").isNumber())
                .andExpect(jsonPath("$.data.referenceNo").value("SO-RSV-001"))
                .andExpect(jsonPath("$.data.status").value("RESERVED"))
                .andExpect(jsonPath("$.data.items[0].sku").value("PART-A"))  // 응답은 sku 순
                .andExpect(jsonPath("$.data.items[0].quantity").value(4))
                .andExpect(jsonPath("$.data.items[1].sku").value("PART-B"));

        assertThat(reservedStock("PART-A")).isEqualTo(4);
        assertThat(reservedStock("PART-B")).isEqualTo(10);  // 가용 2를 모두 예약
        assertThat(currentStock("PART-A")).isEqualTo(10);   // 현재고는 그대로
        assertThat(movementCount("SO-RSV-001")).isZero();   // 예약은 이동 이력을 남기지 않는다
    }

    @Test
    @DisplayName("같은 referenceNo로 같은 내용을 다시 예약하면 200, 다른 내용이면 409 REFERENCE_NO_CONFLICT")
    void reserveAgainWithSameReferenceNo() throws Exception {
        reserve(body("SO-RSV-002", WH, "PART-A", 3)).andExpect(status().isCreated());

        reserve(body("SO-RSV-002", WH, "PART-A", 3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESERVED"))
                .andExpect(jsonPath("$.data.items[0].quantity").value(3));

        reserve(body("SO-RSV-002", WH, "PART-A", 5))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));

        assertThat(reservedStock("PART-A")).isEqualTo(3);  // 한 번만 예약
    }

    @Test
    @DisplayName("가용 재고보다 많이 예약하면 409 INSUFFICIENT_STOCK이고, 다른 부품도 예약되지 않는다")
    void reserveInsufficientStock() throws Exception {
        reserve("""
                {"referenceNo": "SO-RSV-003", "warehouseCode": "WH-HQ-908", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 1}, {"sku": "PART-B", "quantity": 3}]}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));

        reserve(body("SO-RSV-004", WH, "PART-NONE", 1))   // 재고 행이 없는 부품 = 가용 0
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));

        assertThat(reservedStock("PART-A")).isZero();  // 전부 또는 전무
        assertThat(reservedStock("PART-B")).isEqualTo(8);
    }

    @Test
    @DisplayName("예약 요청 값이나 창고가 잘못되면 400")
    void reserveInvalidRequest() throws Exception {
        // 요청마다 다른 번호: 테스트 트랜잭션 하나를 같이 쓰므로 실패한 요청의 번호 선점이 롤백되지 않고 남는다
        reserve(body("SO-RSV-005-0", WH, "PART-A", 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        reserve("""
                {"referenceNo": "SO-RSV-005-1", "warehouseCode": "WH-HQ-908", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 1}, {"sku": "PART-A", "quantity": 2}]}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));

        String[] warehouseCodes = {"WH-XX-999", "WH-BR-001"};
        for (int i = 0; i < warehouseCodes.length; i++) {
            reserve(body("SO-RSV-006-" + i, warehouseCodes[i], "PART-A", 1))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_OUTBOUND_WAREHOUSE"));
        }
        assertThat(reservedStock("PART-A")).isZero();
    }

    @Test
    @DisplayName("예약된 수량은 즉시 출고(I2)로도 가져갈 수 없다")
    void reservedStockIsProtectedFromOutbound() throws Exception {
        reserve(body("SO-RSV-007", WH, "PART-A", 8)).andExpect(status().isCreated());  // 가용 10 -> 2

        mockMvc.perform(post("/internal/inventory/outbounds").contentType(MediaType.APPLICATION_JSON)
                        .content(body("SO-RSV-007-OUT", WH, "PART-A", 3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));
    }


    // ===== I4 확정 =====

    @Test
    @DisplayName("확정하면 현재고와 예약 재고가 함께 줄고 OUTBOUND 이력이 남는다. 다시 확정해도 한 번만 반영된다")
    void confirm() throws Exception {
        long id = reserveAndGetId("SO-RSV-008", "PART-A", 4);

        confirm(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservationId").value(id))
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        confirm(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));

        assertThat(currentStock("PART-A")).isEqualTo(6);
        assertThat(reservedStock("PART-A")).isZero();
        assertThat(quantityChangeSum("SO-RSV-008")).isEqualTo(-4);  // 출고 이력은 한 번만
        assertThat(performedByNames("SO-RSV-008")).containsExactly("김확정");
    }

    @Test
    @DisplayName("같은 번호가 즉시 출고(I2)로 이미 쓰였으면 확정은 409 REFERENCE_NO_CONFLICT이고 예약은 그대로다")
    void confirmWhenReferenceNoAlreadyShipped() throws Exception {
        long id = reserveAndGetId("SO-RSV-009", "PART-A", 2);
        mockMvc.perform(post("/internal/inventory/outbounds").contentType(MediaType.APPLICATION_JSON)
                        .content(body("SO-RSV-009", WH, "PART-A", 1)))
                .andExpect(status().isCreated());

        confirm(id)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));

        assertThat(reservedStock("PART-A")).isEqualTo(2);  // 예약은 남아 있다 (해제로 정리 가능)
        assertThat(currentStock("PART-A")).isEqualTo(9);   // 즉시 출고 1개만 반영
    }


    // ===== I5 해제 =====

    @Test
    @DisplayName("해제하면 예약 재고만 줄고 현재고와 이력은 그대로다. 다시 해제해도 200")
    void cancel() throws Exception {
        long id = reserveAndGetId("SO-RSV-010", "PART-A", 4);

        cancel(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));
        cancel(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        assertThat(reservedStock("PART-A")).isZero();
        assertThat(currentStock("PART-A")).isEqualTo(10);
        assertThat(movementCount("SO-RSV-010")).isZero();
    }

    @Test
    @DisplayName("해제된 예약은 확정할 수 없고, 확정된 예약은 해제할 수 없다 (409 INVALID_RESERVATION_STATUS)")
    void invalidStatusTransition() throws Exception {
        long canceled = reserveAndGetId("SO-RSV-011", "PART-A", 1);
        cancel(canceled).andExpect(status().isOk());
        confirm(canceled)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESERVATION_STATUS"));

        long confirmed = reserveAndGetId("SO-RSV-012", "PART-A", 1);
        confirm(confirmed).andExpect(status().isOk());
        cancel(confirmed)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESERVATION_STATUS"));

        assertThat(currentStock("PART-A")).isEqualTo(9);   // 확정한 1개만 출고
        assertThat(reservedStock("PART-A")).isZero();
    }

    @Test
    @DisplayName("없는 예약을 확정/해제하면 404 RESERVATION_NOT_FOUND, 형식이 틀린 id는 400")
    void reservationNotFound() throws Exception {
        confirm(-1L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RESERVATION_NOT_FOUND"));
        cancel(-1L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("RESERVATION_NOT_FOUND"));
        mockMvc.perform(post(URL + "/abc/cancel"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_TYPE_VALUE"));
    }


    // ===== 창고 비활성화 =====

    @Test
    @DisplayName("창고가 비활성화되면 새 예약과 즉시 출고는 400이지만, 그 전에 잡아 둔 예약은 확정하고 해제할 수 있다")
    void reservationsMadeBeforeDeactivation() throws Exception {
        long toConfirm = reserveAndGetId("SO-RSV-013", "PART-A", 3);
        long toCancel = reserveAndGetId("SO-RSV-014", "PART-A", 2);

        // 창고 비활성화 (W4와 같은 엔티티 메서드). 같은 테스트 트랜잭션이라 서비스도 바뀐 상태를 본다.
        warehouseRepository.findByCode(WH).orElseThrow().deactivate();
        entityManager.flush();

        reserve(body("SO-RSV-015", WH, "PART-A", 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_OUTBOUND_WAREHOUSE"));
        mockMvc.perform(post("/internal/inventory/outbounds").contentType(MediaType.APPLICATION_JSON)
                        .content(body("SO-RSV-016", WH, "PART-A", 1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_OUTBOUND_WAREHOUSE"));

        confirm(toConfirm)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        cancel(toCancel)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        assertThat(currentStock("PART-A")).isEqualTo(7);   // 확정한 3개만 출고
        assertThat(reservedStock("PART-A")).isZero();
    }


    // ===== 도우미 =====

    private ResultActions reserve(String body) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions confirm(long reservationId) throws Exception {
        return mockMvc.perform(post(URL + "/" + reservationId + "/confirm")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"performedBy": "HQ001", "performedByName": "김확정"}
                        """));
    }

    private ResultActions cancel(long reservationId) throws Exception {
        return mockMvc.perform(post(URL + "/" + reservationId + "/cancel"));
    }

    // 예약하고 응답의 reservationId를 꺼낸다 (확정/해제 경로에 쓴다)
    private long reserveAndGetId(String referenceNo, String sku, int quantity) throws Exception {
        String json = reserve(body(referenceNo, WH, sku, quantity))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.data.reservationId")).longValue();
    }

    private String body(String referenceNo, String warehouseCode, String sku, int quantity) {
        return """
                {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001",
                 "items": [{"sku": "%s", "quantity": %d}]}
                """.formatted(referenceNo, warehouseCode, sku, quantity);
    }

    private void insertStock(String sku, int current, int reserved) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, ?, 0)
                """, sku, WH, current, reserved);
    }

    // flush: 변경 감지로 미뤄진 UPDATE/INSERT를 DB에 먼저 보낸 뒤 SQL로 확인
    private int currentStock(String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, WH, sku);
    }

    private int reservedStock(String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT reserved_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, WH, sku);
    }

    private int movementCount(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ?", Integer.class, referenceNo);
    }

    private int quantityChangeSum(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT sum(quantity_change) FROM stock_movements WHERE reference_no = ? AND movement_type = 'OUTBOUND'",
                Integer.class, referenceNo);
    }

    // 이 번호로 남은 이력들의 담당자 이름 (sku 순)
    private List<String> performedByNames(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForList(
                "SELECT performed_by_name FROM stock_movements WHERE reference_no = ? ORDER BY sku",
                String.class, referenceNo);
    }
}
