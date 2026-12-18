package erp.inventory.stock.application;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.stock.application.dto.inbound.InboundItemRequest;
import erp.inventory.stock.application.dto.inbound.InboundRequest;
import erp.inventory.stock.application.dto.safety.SafetyStockRequest;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/*
 * 안전재고 설정(S4) 동시성 테스트. 실제로 커밋되어야 하므로 @Transactional을 붙이지 않고,
 * 실행마다 다른 창고를 만들어 쓰고 @AfterEach에서 지운다 (AdjustmentConcurrencyTest와 같은 방식).
 */
@SpringBootTest
class SafetyStockConcurrencyTest {

    private static final String PART = "PART-SAFE";
    private static final int ROUNDS = 40;

    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;   // 이번 실행 전용 창고

    @Autowired
    private SafetyStockService safetyStockService;

    @Autowired
    private InboundService inboundService;

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final AuthUser staff = new AuthUser("HQ001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        warehouseService.createWarehouse(new WarehouseCreateRequest(
                warehouse, "안전재고 동시성 테스트", WarehouseType.HQ, "서울", null));
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 0, 0, 0)
                """, PART, warehouse);
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("입고와 안전재고 설정이 동시에 와도 입고 수량이 사라지지 않는다 (재고 행 락으로 순서대로 처리)")
    void concurrentInboundAndSafetyStockKeepBoth() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 1; i <= ROUNDS; i++) {
            String referenceNo = "PO-SAFE-" + runId + "-" + i;
            int safetyStock = i;
            // 입고 +1과 안전재고 설정을 번갈아 넣는다
            futures.add(executor.submit(() -> inboundService.receive(new InboundRequest(
                    referenceNo, warehouse, "HQ001", null, List.of(new InboundItemRequest(PART, 1))))));
            futures.add(executor.submit(() -> safetyStockService.setSafetyStock(staff,
                    new SafetyStockRequest(warehouse, PART, safetyStock))));
        }
        for (Future<?> future : futures) {
            future.get(30, TimeUnit.SECONDS);  // 실패하면 예외 -> 테스트 실패
        }

        // 락이 없으면 안전재고 설정이 예전에 읽은 현재고를 다시 써서 입고가 사라진다 (이력 합계 40, 현재고 40 미만)
        Integer current = jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, PART);
        Integer movementSum = jdbcTemplate.queryForObject(
                "SELECT sum(quantity_change) FROM stock_movements WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouse, PART);
        assertThat(movementSum).isEqualTo(ROUNDS);
        assertThat(current).isEqualTo(ROUNDS);
    }

    @Test
    @DisplayName("입고와 같은 안전재고(20) 설정이 동시에 와도 입고 수량과 안전재고가 모두 남는다 (실행 순서와 상관없이)")
    void concurrentInboundKeepsSafetyStock() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 1; i <= ROUNDS; i++) {
            String referenceNo = "PO-SAFE-KEEP-" + runId + "-" + i;
            futures.add(executor.submit(() -> inboundService.receive(new InboundRequest(
                    referenceNo, warehouse, "HQ001", null, List.of(new InboundItemRequest(PART, 1))))));
            // 모든 설정 요청이 같은 값이라 어느 것이 마지막에 끝나도 결과는 20이어야 한다
            futures.add(executor.submit(() -> safetyStockService.setSafetyStock(staff,
                    new SafetyStockRequest(warehouse, PART, 20))));
        }
        for (Future<?> future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }

        // 입고가 예전에 읽은 안전재고(0)를 다시 쓰면 safety_stock이 0으로 돌아간다 -> 현재고만으로는 알 수 없어 함께 확인
        Integer current = jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, PART);
        Integer safety = jdbcTemplate.queryForObject(
                "SELECT safety_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, PART);
        assertThat(current).isEqualTo(ROUNDS);
        assertThat(safety).isEqualTo(20);
    }
}
