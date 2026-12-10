package erp.inventory.stock.application;


import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.InboundItemRequest;
import erp.inventory.stock.application.dto.InboundRequest;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.application.dto.WarehouseUpdateRequest;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*
 * 입고 반영 동시성 테스트.
 *
 * 클래스에 @Transactional을 붙이지 않는다 (WarehouseConcurrencyTest와 같은 이유: 요청이 실제로 커밋돼야 한다).
 * 시드 데이터를 건드리지 않도록 테스트 전용 본사 창고(WH-HQ-902)에만 입고하고,
 * 끝나면 그 창고의 이력 -> 재고 -> 창고 순으로 지운다 (FK 순서).
 */
@SpringBootTest
public class InboundConcurrencyTest {

    private static final String WAREHOUSE = "WH-HQ-902";

    @Autowired
    private InboundService inboundService;

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private ExecutorService executor;
    private Long warehouseId;   // 창고 비활성화(W4)는 id로 호출한다.

    @BeforeEach
    void setUp() {
        warehouseId = warehouseService.createWarehouse(new WarehouseCreateRequest(
                WAREHOUSE, "입고 테스트 본사", WarehouseType.HQ, "서울", null)).id();
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }

        // 입고 처리 기록에는 창고 코드가 없으므로, 이 테스트가 쓰는 입고 번호 접두사(GR-CON-)로 지운다.
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE reference_no LIKE 'GR-CON-%'");

        // 이력은 append-only라 애플리케이션 코드에는 삭제 기능이 없다 -> 테스트 정리만 SQL로 직접 지운다.
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", WAREHOUSE);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", WAREHOUSE);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", WAREHOUSE);
    }

    @Test
    @DisplayName("같은 재고에 다른 입고 두 건이 동시에 오면 뒤 요청이 기다렸다가 처리되어 두 수량이 모두 반영된다")
    void concurrentInboundsToSameStock() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        inboundService.receive(request("GR-CON-000", "PART-A", 100));  // 시작 재고 100

        Future<InboundResult> requestB = transactionTemplate.execute(status -> {
            // 요청 A: +10. 아직 커밋 전 (재고 행 락을 잡은 상태)
            inboundService.receive(request("GR-CON-001", "PART-A", 10));

            // 요청 B: +5 (다른 스레드)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request("GR-CON-002", "PART-A", 5)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 재고 행 락 때문에 기다리는 중
            return future;
        });  // 여기서 A 커밋 -> 락 해제 -> B 진행

        assertThat(requestB.get(5, TimeUnit.SECONDS).created()).isTrue();
        assertThat(currentStock("PART-A")).isEqualTo(115);  // 갱신 손실이면 110 또는 105
    }

    @Test
    @DisplayName("같은 referenceNo 요청 두 건이 동시에 오면 한 번만 반영되고 나머지는 처음 결과를 돌려받는다")
    void concurrentRetryWithSameReferenceNo() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<InboundResult> retry = transactionTemplate.execute(status -> {
            // 요청 A: 처음 요청. 아직 커밋 전
            inboundService.receive(request("GR-CON-003", "PART-B", 10));

            // 요청 B: 응답을 못 받았다고 생각한 호출자의 재시도 (같은 referenceNo, 다른 스레드)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request("GR-CON-003", "PART-B", 10)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 A가 만든 재고 행 때문에 기다리는 중
            return future;
        });

        InboundResult result = retry.get(5, TimeUnit.SECONDS);
        assertThat(result.created()).isFalse();              // 재시도는 "이미 처리됨"
        assertThat(result.response().items()).hasSize(1);
        assertThat(currentStock("PART-B")).isEqualTo(10);   // 두 번 반영되지 않음
        assertThat(inboundMovementCount("GR-CON-003")).isEqualTo(1);
    }

    @Test
    @DisplayName("부품 순서가 서로 다른 입고 요청이 동시에 많이 와도 데드락 없이 모두 반영된다")
    void manyConcurrentInboundsWithDifferentItemOrders() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<String> skus = List.of("PART-C", "PART-D", "PART-E", "PART-F");
        int requestCount = 20;

        List<Future<InboundResult>> futures = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            // 요청마다 부품 순서를 섞는다 (C,D,E,F / F,C,E,D / ...)
            List<String> shuffled = new ArrayList<>(skus);
            Collections.shuffle(shuffled, new Random(i));
            List<InboundItemRequest> items = shuffled.stream()
                    .map(sku -> new InboundItemRequest(sku, 1))
                    .toList();
            InboundRequest request = new InboundRequest("GR-CON-1" + i, WAREHOUSE, "HQ001", items);

            futures.add(executor.submit(() -> inboundService.receive(request)));
        }

        for (Future<InboundResult> future : futures) {
            assertThat(future.get(20, TimeUnit.SECONDS).created()).isTrue();  // 데드락이면 예외 발생
        }
        for (String sku : skus) {
            assertThat(currentStock(sku)).isEqualTo(requestCount);  // 부품마다 정확히 +20
        }
    }

    @Test
    @DisplayName("같은 referenceNo로 sku가 다른 요청 두 건이 동시에 오면 먼저 온 요청만 반영된다")
    void concurrentSameReferenceNoWithDifferentSkus() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<InboundResult> second = transactionTemplate.execute(status -> {
            // 요청 A: GR-CON-004로 PART-G 입고. 아직 커밋 전 (입고 번호를 선점한 상태)
            inboundService.receive(request("GR-CON-004", "PART-G", 10));

            // 요청 B: 같은 번호로 PART-H 입고 (재고 행이 겹치지 않으므로 재고 락으로는 막을 수 없다)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request("GR-CON-004", "PART-H", 7)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 입고 번호 선점(INSERT) 단계에서 기다리는 중
            return future;
        });  // A 커밋 -> B는 "이미 처리된 번호"로 판단

        InboundResult result = second.get(5, TimeUnit.SECONDS);
        assertThat(result.created()).isFalse();
        assertThat(result.response().items()).extracting("sku").containsExactly("PART-G");  // A의 결과
        assertThat(currentStock("PART-G")).isEqualTo(10);
        assertThat(stockRowCount("PART-H")).isZero();             // B의 부품은 재고 행조차 생기지 않음
        assertThat(inboundMovementCount("GR-CON-004")).isEqualTo(1);
    }

    @Test
    @DisplayName("입고가 진행 중이면 창고 비활성화는 입고가 끝날 때까지 기다린다")
    void deactivationWaitsForInbound() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<?> deactivation = transactionTemplate.execute(status -> {
            // 입고: 창고 공유 락을 잡은 채 아직 커밋 전
            inboundService.receive(request("GR-CON-005", "PART-I", 10));

            // 관리자의 창고 비활성화 (다른 스레드)
            Future<?> future = executor.submit(() -> warehouseService.updateWarehouse(
                    warehouseId, new WarehouseUpdateRequest(null, null, null, false)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // 비활성화는 창고 행 락(FOR UPDATE) 때문에 기다리는 중
            return future;
        });  // 입고 커밋 -> 공유 락 해제 -> 비활성화 진행

        deactivation.get(5, TimeUnit.SECONDS);
        assertThat(currentStock("PART-I")).isEqualTo(10);  // 입고는 "비활성화 전"에 끝났다
        assertThat(isActive()).isFalse();
    }

    @Test
    @DisplayName("창고 비활성화가 진행 중이면 입고는 기다렸다가, 비활성화가 끝나면 400으로 거부된다")
    void inboundWaitsForDeactivationAndIsRejected() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<InboundResult> inbound = transactionTemplate.execute(status -> {
            // 창고 비활성화: 창고 행 락(FOR UPDATE)을 잡은 채 아직 커밋 전
            warehouseService.updateWarehouse(warehouseId, new WarehouseUpdateRequest(null, null, null, false));

            // 입고 (다른 스레드)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request("GR-CON-006", "PART-J", 10)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // 입고는 창고 공유 락(FOR SHARE) 때문에 기다리는 중
            return future;
        });  // 비활성화 커밋 -> 입고는 "비활성" 상태를 읽는다

        assertThatThrownBy(() -> inbound.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()  // 다른 스레드에서 난 예외는 ExecutionException에 감싸져 온다
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INBOUND_WAREHOUSE);
        assertThat(inboundMovementCount("GR-CON-006")).isZero();
        assertThat(receiptCount("GR-CON-006")).isZero();  // 롤백되어 입고 번호 선점도 사라짐 -> 다시 시도 가능
    }


    // ===== 도우미 =====

    private InboundRequest request(String referenceNo, String sku, int quantity) {
        return new InboundRequest(referenceNo, WAREHOUSE, "HQ001", List.of(new InboundItemRequest(sku, quantity)));
    }

    private int currentStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, WAREHOUSE, sku);
    }

    private int inboundMovementCount(String referenceNo) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ? AND movement_type = 'INBOUND'",
                Integer.class, referenceNo);
    }

    private int stockRowCount(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, WAREHOUSE, sku);
    }

    private int receiptCount(String referenceNo) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM inbound_receipts WHERE reference_no = ?", Integer.class, referenceNo);
    }

    private boolean isActive() {
        return jdbcTemplate.queryForObject(
                "SELECT active FROM warehouses WHERE code = ?", Boolean.class, WAREHOUSE);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
