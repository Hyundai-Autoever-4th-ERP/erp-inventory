package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.adjustment.AdjustmentRequest;
import erp.inventory.stock.application.dto.adjustment.AdjustmentResult;
import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import erp.inventory.stock.domain.adjustment.AdjustmentType;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/*
 * 재고 조정(A1) 동시성, 롤백 테스트. 실제로 커밋/롤백되어야 하므로 @Transactional을 붙이지 않고,
 * 실행마다 다른 창고를 만들어 쓰고 @AfterEach에서 지운다 (OutboundConcurrencyTest와 같은 방식).
 */
@SpringBootTest
class AdjustmentConcurrencyTest {

    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;   // 이번 실행 전용 창고

    @Autowired
    private AdjustmentService adjustmentService;

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ItemClient itemClient;

    private final AuthUser manager = new AuthUser("HQ001", "테스터", Role.HQ_MANAGER, TenancyType.HQ, "HQ");

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        given(itemClient.findBySku(anyString()))
                .willAnswer(invocation -> Optional.of(new ItemInfo(invocation.getArgument(0), "부품", "기타", true)));
        warehouseService.createWarehouse(new WarehouseCreateRequest(
                warehouse, "조정 동시성 테스트", WarehouseType.HQ, "서울", null));
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
        jdbcTemplate.update("DELETE FROM adjustment_receipts WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("같은 화면 값(현재 재고 20)으로 동시에 조정하면 하나만 성공하고 나머지는 409 (다중 탭 동시 조정)")
    void concurrentAdjustmentsOnlyFirstWins() throws Exception {
        adjust(AdjustmentType.INCREASE, "PART-A", 20, 0);  // 현재고 20

        executor = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            futures.add(executor.submit(() -> adjust(AdjustmentType.DECREASE, "PART-A", 1, 20)));
        }

        int succeeded = 0;
        int conflicted = 0;
        for (Future<?> future : futures) {
            try {
                future.get(20, TimeUnit.SECONDS);
                succeeded++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(BusinessException.class)
                        .extracting("errorCode").isEqualTo(ErrorCode.STOCK_CHANGED);
                conflicted++;
            }
        }

        // 락이 없으면 여러 요청이 20을 보고 모두 성공해 갱신 손실이 생긴다 (이력은 여러 건인데 재고는 19)
        assertThat(succeeded).isEqualTo(1);
        assertThat(conflicted).isEqualTo(19);
        assertThat(currentStock("PART-A")).isEqualTo(19);
        assertThat(movementSum("PART-A")).isEqualTo(19);  // 이력의 합계 = 현재고
    }

    @Test
    @DisplayName("처음 들어오는 부품을 동시에 추가해도 재고 행은 하나이고, 하나만 반영된다")
    void concurrentAddsOnNewStock() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(executor.submit(() -> adjust(AdjustmentType.INCREASE, "PART-NEW", 3, 0)));
        }
        int succeeded = 0;
        for (Future<?> future : futures) {
            try {
                future.get(20, TimeUnit.SECONDS);
                succeeded++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(BusinessException.class)
                        .extracting("errorCode").isEqualTo(ErrorCode.STOCK_CHANGED);
            }
        }

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = 'PART-NEW'", Integer.class, warehouse);
        assertThat(rows).isEqualTo(1);
        assertThat(succeeded).isEqualTo(1);
        assertThat(currentStock("PART-NEW")).isEqualTo(3);
    }

    @Test
    @DisplayName("없던 조합에서 조정이 실패하면(감소 결과 음수, 실사 0) 미리 만든 재고 행도 롤백되어 남지 않는다")
    void failedAdjustmentLeavesNoEmptyRow() {
        // 이 클래스는 @Transactional이 없어서 서비스의 트랜잭션이 실제로 커밋/롤백된다
        // (컨트롤러 테스트는 테스트 트랜잭션에 합류하므로 롤백 여부를 확인할 수 없다)
        assertThatThrownBy(() -> adjust(AdjustmentType.DECREASE, "PART-GHOST", 1, 0))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_ADJUSTED_STOCK);
        assertThatThrownBy(() -> adjust(AdjustmentType.STOCKTAKE, "PART-GHOST", 0, 0))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.NO_STOCK_CHANGE);

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = 'PART-GHOST'", Integer.class, warehouse);
        assertThat(rows).isZero();
    }

    @Test
    @DisplayName("같은 요청 키로 동시에 10번 보내도 한 번만 반영된다 (1건 201, 9건 200)")
    void concurrentSameKeyAppliedOnce() throws Exception {
        adjust(AdjustmentType.INCREASE, "PART-A", 20, 0);  // 현재고 20

        executor = Executors.newFixedThreadPool(8);
        List<Future<AdjustmentResult>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(executor.submit(() -> adjustWithKey("KEY-SAME", AdjustmentType.DECREASE, "PART-A", 3, 20)));
        }
        int created = 0;
        for (Future<AdjustmentResult> future : futures) {
            AdjustmentResult result = future.get(20, TimeUnit.SECONDS);  // 실패하면 예외 -> 테스트 실패
            if (result.created()) {
                created++;
            }
            assertThat(result.response().quantityChange()).isEqualTo(-3);
        }

        assertThat(created).isEqualTo(1);
        assertThat(currentStock("PART-A")).isEqualTo(17);
        assertThat(movementSum("PART-A")).isEqualTo(17);   // +20, -3 한 번
    }

    @Test
    @DisplayName("실패한 요청의 요청 키는 남지 않아서 같은 키로 다시 시도할 수 있다 (처리 기록도 롤백)")
    void failedKeyCanBeRetried() {
        adjust(AdjustmentType.INCREASE, "PART-A", 5, 0);  // 현재고 5

        // 화면 값이 틀려서 409 -> 처리 기록 행도 롤백
        assertThatThrownBy(() -> adjustWithKey("KEY-RETRY", AdjustmentType.DECREASE, "PART-A", 2, 4))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.STOCK_CHANGED);

        // 현재 재고를 다시 보고 같은 키로 재시도 -> 처음 처리로 반영 (201)
        AdjustmentResult result = adjustWithKey("KEY-RETRY", AdjustmentType.DECREASE, "PART-A", 2, 5);
        assertThat(result.created()).isTrue();
        assertThat(currentStock("PART-A")).isEqualTo(3);
    }

    private void adjust(AdjustmentType type, String sku, int quantity, int expectedCurrentStock) {
        adjustWithKey(UUID.randomUUID().toString(), type, sku, quantity, expectedCurrentStock);
    }

    // 요청 키는 실행마다 다르게 (runId): 지난 실행의 처리 기록과 겹치지 않게
    private AdjustmentResult adjustWithKey(String idempotencyKey, AdjustmentType type, String sku, int quantity,
                                           int expectedCurrentStock) {
        return adjustmentService.adjust(manager, new AdjustmentRequest(runId + "-" + idempotencyKey,
                warehouse, sku, type, quantity, expectedCurrentStock, AdjustmentReason.STOCKTAKE, null));
    }

    private int movementSum(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT sum(quantity_change) FROM stock_movements WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouse, sku);
    }

    private int currentStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, sku);
    }
}
