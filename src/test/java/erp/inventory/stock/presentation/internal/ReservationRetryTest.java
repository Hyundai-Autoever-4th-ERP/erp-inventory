package erp.inventory.stock.presentation.internal;

import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 예약(I3) 실패 후 재시도 테스트.
 * @Transactional을 붙이지 않는다: 요청마다 실제로 커밋/롤백되어야
 * "실패한 요청이 선점한 예약 번호가 롤백으로 사라졌는지"를 확인할 수 있다.
 * (ReservationControllerTest는 테스트 트랜잭션 하나를 같이 써서, 실패한 요청의 선점 행이 테스트가 끝날 때까지 남는다)
 * 대신 실행 전용 창고/번호를 쓰고, 끝나면 이번 실행이 만든 데이터만 지운다.
 */
@SpringBootTest
public class ReservationRetryTest {

    // JUnit은 테스트 메서드마다 인스턴스를 새로 만든다 -> 테스트(실행)마다 다른 값
    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;         // 이번 실행 전용 창고
    private final String refPrefix = "RSV-RETRY-" + runId + "-";  // 이번 실행의 입고/예약 번호 접두사

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        warehouseService.createWarehouse(new WarehouseCreateRequest(
                warehouse, "재시도 테스트 본사", WarehouseType.HQ, "서울", null));
    }

    @AfterEach
    void tearDown() {
        // 이번 실행이 만든 데이터만 지운다 (FK 순서: 예약 항목 -> 예약, 이력 -> 재고 -> 창고)
        jdbcTemplate.update("""
                DELETE FROM reservation_items
                WHERE reservation_id IN (SELECT id FROM reservations WHERE warehouse_code = ?)
                """, warehouse);
        jdbcTemplate.update("DELETE FROM reservations WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("재고 부족으로 409를 받은 뒤 부족한 부품을 입고하고 같은 번호, 같은 내용으로 다시 요청하면 201로 한 번만 예약된다")
    void retryAfterInsufficientStock() throws Exception {
        String referenceNo = refPrefix + "SO-1";
        String request = """
                {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 3}, {"sku": "PART-B", "quantity": 5}]}
                """.formatted(referenceNo, warehouse);
        inbound(refPrefix + "IN-1", "PART-A", 10);
        inbound(refPrefix + "IN-2", "PART-B", 2);   // PART-B는 5개가 필요한데 2개뿐

        // 1. 첫 요청: PART-B 부족 -> 409. 트랜잭션이 롤백되어 선점한 예약 번호도 사라진다.
        reserve(request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));
        assertThat(reservationCount(referenceNo)).isZero();
        assertThat(reservedStock("PART-A")).isZero();   // 충분했던 PART-A도 예약되지 않았다

        // 2. 부족한 PART-B 입고 (2 -> 5)
        inbound(refPrefix + "IN-3", "PART-B", 3);

        // 3. 같은 번호, 같은 내용으로 재시도 -> 처음 예약과 같이 201
        reserve(request)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RESERVED"));

        // 4. 응답을 못 받았다고 생각한 재시도 한 번 더 -> 200 (다시 예약하지 않음)
        reserve(request).andExpect(status().isOk());

        assertThat(reservationCount(referenceNo)).isEqualTo(1);
        assertThat(reservedStock("PART-A")).isEqualTo(3);   // 한 번만 반영
        assertThat(reservedStock("PART-B")).isEqualTo(5);
    }


    // ===== 도우미 =====

    private ResultActions reserve(String body) throws Exception {
        return mockMvc.perform(post("/internal/inventory/reservations")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // 입고(I1) API로 재고를 만든다. 요청마다 실제로 커밋된다.
    private void inbound(String referenceNo, String sku, int quantity) throws Exception {
        mockMvc.perform(post("/internal/inventory/inbounds").contentType(MediaType.APPLICATION_JSON).content("""
                        {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001",
                         "items": [{"sku": "%s", "quantity": %d}]}
                        """.formatted(referenceNo, warehouse, sku, quantity)))
                .andExpect(status().isCreated());
    }

    private int reservationCount(String referenceNo) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM reservations WHERE reference_no = ?", Integer.class, referenceNo);
    }

    private int reservedStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT reserved_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, sku);
    }
}
