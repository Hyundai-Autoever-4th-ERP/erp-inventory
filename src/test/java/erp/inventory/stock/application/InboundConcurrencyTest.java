package erp.inventory.stock.application;


import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.inbound.InboundItemRequest;
import erp.inventory.stock.application.dto.inbound.InboundRequest;
import erp.inventory.stock.application.dto.inbound.InboundResult;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.*;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*
 * 입고 반영 동시성 테스트.
 *
 * 클래스에 @Transactional을 붙이지 않는다 (WarehouseConcurrencyTest와 같은 이유: 요청이 실제로 커밋돼야 한다).
 * 창고 코드와 입고 번호는 실행마다 고유한 값을 쓰고, 끝나면 그 값만 지운다 (이력 -> 재고 -> 창고, FK 순서).
 * -> 시드 데이터, 다른 실행의 데이터, 같은 코드의 기존 창고를 건드리지 않는다.
 */
@SpringBootTest
public class InboundConcurrencyTest {

    // JUnit은 테스트 메서드마다 인스턴스를 새로 만든다 -> 테스트(실행)마다 다른 값
    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;       // 이번 실행 전용 창고
    private final String refPrefix = "GR-CON-" + runId + "-";  // 이번 실행의 입고 번호 접두사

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
                warehouse, "입고 테스트 본사", WarehouseType.HQ, "서울", null)).id();
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }

        // 입고 처리 기록에는 창고 코드가 없으므로, 이번 실행의 입고 번호 접두사로 지운다.
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");

        // 이력은 append-only라 애플리케이션 코드에는 삭제 기능이 없다 -> 테스트 정리만 SQL로 직접 지운다.
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("한 품목의 수량이 범위를 넘으면 다른 품목과 입고 번호도 함께 롤백된다")
    void rollbackEveryLineOnOverflow() {
        inboundService.receive(request(ref("full"), "PART-B", Integer.MAX_VALUE));
        InboundRequest incoming = new InboundRequest(ref("overflow"), warehouse, "HQ001", null, List.of(
                new InboundItemRequest("PART-A", 2), new InboundItemRequest("PART-B", 1)));

        assertThatThrownBy(() -> inboundService.receive(incoming))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(currentStock("PART-B")).isEqualTo(Integer.MAX_VALUE);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = 'PART-A'",
                Integer.class, warehouse)).isZero();
        assertThat(receiptCount(ref("overflow"))).isZero();
        assertThat(inboundMovementCount(ref("overflow"))).isZero();
    }

    @Test
    @DisplayName("기존 재고와 신규 부품을 함께 입고하면 품목별로 한 번만 더하고 예약·안전 재고와 위치를 유지한다")
    void addNewAndExistingStocksOnce() {
        inboundService.receive(request(ref("seed"), "PART-B", 10));
        jdbcTemplate.update("""
                UPDATE stocks SET reserved_stock = 3, safety_stock = 4, location = 'A-12'
                WHERE warehouse_code = ? AND sku = 'PART-B'
                """, warehouse);
        InboundRequest incoming = new InboundRequest(ref("mix"), warehouse, "HQ001", null, List.of(
                new InboundItemRequest("PART-B", 7), new InboundItemRequest("PART-A", 2)));

        assertThat(inboundService.receive(incoming).created()).isTrue();
        assertThat(inboundService.receive(incoming).created()).isFalse();

        assertThat(currentStock("PART-A")).isEqualTo(2);
        assertThat(currentStock("PART-B")).isEqualTo(17);
        assertThat(inboundMovementCount(ref("mix"))).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = 'PART-B'
                AND reserved_stock = 3 AND safety_stock = 4 AND location = 'A-12'
                """, Integer.class, warehouse)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 재고에 다른 입고 두 건이 동시에 오면 뒤 요청이 기다렸다가 처리되어 두 수량이 모두 반영된다")
    void concurrentInboundsToSameStock() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        inboundService.receive(request(ref("000"), "PART-A", 100));  // 시작 재고 100

        Future<InboundResult> requestB = transactionTemplate.execute(status -> {
            // 요청 A: +10. 아직 커밋 전 (재고 행 락을 잡은 상태)
            inboundService.receive(request(ref("001"), "PART-A", 10));

            // 요청 B: +5 (다른 스레드)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request(ref("002"), "PART-A", 5)));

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
            inboundService.receive(request(ref("003"), "PART-B", 10));

            // 요청 B: 응답을 못 받았다고 생각한 호출자의 재시도 (같은 referenceNo, 다른 스레드)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request(ref("003"), "PART-B", 10)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 A가 만든 재고 행 때문에 기다리는 중
            return future;
        });

        InboundResult result = retry.get(5, TimeUnit.SECONDS);
        assertThat(result.created()).isFalse();              // 재시도는 "이미 처리됨"
        assertThat(result.response().items()).hasSize(1);
        assertThat(currentStock("PART-B")).isEqualTo(10);   // 두 번 반영되지 않음
        assertThat(inboundMovementCount(ref("003"))).isEqualTo(1);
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
            InboundRequest request = new InboundRequest(ref("MANY-" + i), warehouse, "HQ001", null, items);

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
    @DisplayName("같은 referenceNo로 sku가 다른 요청 두 건이 동시에 오면 먼저 온 요청만 반영되고 뒤 요청은 409로 거부된다")
    void concurrentSameReferenceNoWithDifferentSkus() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<InboundResult> second = transactionTemplate.execute(status -> {
            // 요청 A: 004번으로 PART-G 입고. 아직 커밋 전 (입고 번호를 선점한 상태)
            inboundService.receive(request(ref("004"), "PART-G", 10));

            // 요청 B: 같은 번호로 PART-H 입고 (재고 행이 겹치지 않으므로 재고 락으로는 막을 수 없다)
            Future<InboundResult> future = executor.submit(
                    () -> inboundService.receive(request(ref("004"), "PART-H", 7)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 입고 번호 선점(INSERT) 단계에서 기다리는 중
            return future;
        });  // A 커밋 -> B는 "이미 다른 내용으로 처리된 번호"로 판단

        assertThatThrownBy(() -> second.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.REFERENCE_NO_CONFLICT);
        assertThat(currentStock("PART-G")).isEqualTo(10);
        assertThat(stockRowCount("PART-H")).isZero();             // B의 부품은 재고 행조차 생기지 않음
        assertThat(inboundMovementCount(ref("004"))).isEqualTo(1);
    }

    @Test
    @DisplayName("입고가 진행 중이면 창고 비활성화는 입고가 끝날 때까지 기다린다")
    void deactivationWaitsForInbound() throws Exception {
        executor = Executors.newSingleThreadExecutor();

        Future<?> deactivation = transactionTemplate.execute(status -> {
            // 입고: 창고 공유 락을 잡은 채 아직 커밋 전
            inboundService.receive(request(ref("005"), "PART-I", 10));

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
                    () -> inboundService.receive(request(ref("006"), "PART-J", 10)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // 입고는 창고 공유 락(FOR SHARE) 때문에 기다리는 중
            return future;
        });  // 비활성화 커밋 -> 입고는 "비활성" 상태를 읽는다

        assertThatThrownBy(() -> inbound.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()  // 다른 스레드에서 난 예외는 ExecutionException에 감싸져 온다
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INBOUND_WAREHOUSE);
        assertThat(inboundMovementCount(ref("006"))).isZero();
        assertThat(receiptCount(ref("006"))).isZero();  // 롤백되어 입고 번호 선점도 사라짐 -> 다시 시도 가능
    }


    // ===== 도우미 =====

    // 이번 실행 전용 번호 (예: GR-CON-1a2b3c4d-001)
    private String ref(String name) {
        return refPrefix + name;
    }

    private InboundRequest request(String referenceNo, String sku, int quantity) {
        return new InboundRequest(referenceNo, warehouse, "HQ001", null, List.of(new InboundItemRequest(sku, quantity)));
    }

    private int currentStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouse, sku);
    }

    private int inboundMovementCount(String referenceNo) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ? AND movement_type = 'INBOUND'",
                Integer.class, referenceNo);
    }

    private int stockRowCount(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouse, sku);
    }

    private int receiptCount(String referenceNo) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM inbound_receipts WHERE reference_no = ?", Integer.class, referenceNo);
    }

    private boolean isActive() {
        return jdbcTemplate.queryForObject(
                "SELECT active FROM warehouses WHERE code = ?", Boolean.class, warehouse);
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
