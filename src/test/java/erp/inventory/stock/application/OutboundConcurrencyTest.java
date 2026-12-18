package erp.inventory.stock.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.inbound.InboundItemRequest;
import erp.inventory.stock.application.dto.inbound.InboundRequest;
import erp.inventory.stock.application.dto.outbound.OutboundItemRequest;
import erp.inventory.stock.application.dto.outbound.OutboundRequest;
import erp.inventory.stock.application.dto.outbound.OutboundResult;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*
 * 즉시 출고 동시성 테스트. (InboundConcurrencyTest와 같은 방식: 실제 커밋 + 전용 창고 + SQL 정리)
 * 창고 코드와 입고/출고 번호는 실행마다 고유한 값을 쓰고, 정리할 때도 그 값만 지운다.
 * -> 다른 실행이나 기존 데이터(같은 코드의 창고 등)를 건드리지 않는다.
 */
@SpringBootTest
public class OutboundConcurrencyTest {
    
    // JUnit은 테스트 메서드마다 인스턴스를 새로 만든다 -> 테스트(실행)마다 다른 값
    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;        // 이번 실행 전용 창고
    private final String refPrefix = "OUT-CON-" + runId + "-";  // 이번 실행의 입고/출고 번호 접두사
    
    @Autowired
    private OutboundService outboundService;

    @Autowired
    private InboundService inboundService;

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        warehouseService.createWarehouse(new WarehouseCreateRequest(
                warehouse, "출고 테스트 본사", WarehouseType.HQ, "서울", null));
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
        // 이력은 append-only라 애플리케이션에는 삭제 기능이 없다 -> 테스트 정리만 SQL로 직접 지운다.
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");
        jdbcTemplate.update("DELETE FROM outbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("재고 10개에 7개 출고 두 건이 동시에 오면 뒤 요청은 기다렸다가 재고 부족으로 거부된다")
    void concurrentOutboundsCompeteForStock() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        receive(ref("IN-1"), List.of("PART-A"), 10);

        Future<OutboundResult> second = transactionTemplate.execute(status -> {
            // 출고 A: 7개. 아직 커밋 전 (재고 행 락을 잡은 상태)
            outboundService.ship(request(ref("001"), "PART-A", 7));

            // 출고 B: 7개 (다른 스레드)
            Future<OutboundResult> future = executor.submit(
                    () -> outboundService.ship(request(ref("002"), "PART-A", 7)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 재고 행 락 때문에 기다리는 중
            return future;
        });  // A 커밋 -> B는 남은 3개를 보고 판단

        assertThatThrownBy(() -> second.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()  // 다른 스레드에서 난 예외는 ExecutionException에 감싸져 온다
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
        assertThat(currentStock("PART-A")).isEqualTo(3);  // 락이 없으면 둘 다 10을 보고 출고 -> 3 (갱신 손실)
    }

    @Test
    @DisplayName("재고 부족으로 실패한 출고 번호는 재고가 채워진 뒤 같은 번호로 다시 출고할 수 있다")
    void retryAfterInsufficientStock() {
        receive(ref("IN-2"), List.of("PART-B"), 2);

        assertThatThrownBy(() -> outboundService.ship(request(ref("003"), "PART-B", 5)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INSUFFICIENT_STOCK);

        receive(ref("IN-3"), List.of("PART-B"), 10);  // 재고 보충 (2 -> 12)

        OutboundResult result = outboundService.ship(request(ref("003"), "PART-B", 5));
        assertThat(result.created()).isTrue();  // 실패했을 때 출고 번호 선점도 롤백됐으므로 처음 처리로 본다
        assertThat(currentStock("PART-B")).isEqualTo(7);
    }

    @Test
    @DisplayName("재고보다 많은 출고 요청이 동시에 몰려도 재고만큼만 성공하고 재고는 음수가 되지 않는다")
    void manyConcurrentOutboundsNeverGoNegative() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<String> skus = List.of("PART-C", "PART-D", "PART-E");
        receive(ref("IN-4"), skus, 20);  // 부품마다 20개

        int requestCount = 30;  // 부품마다 1개씩 30건 -> 20건만 성공해야 한다
        List<Future<OutboundResult>> futures = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            List<String> shuffled = new ArrayList<>(skus);
            Collections.shuffle(shuffled, new Random(i));  // 요청마다 부품 순서를 섞는다 (데드락 확인)
            List<OutboundItemRequest> items = shuffled.stream()
                    .map(sku -> new OutboundItemRequest(sku, 1))
                    .toList();
            OutboundRequest request = new OutboundRequest(ref("MANY-" + i), warehouse, "HQ001", null, items);
            futures.add(executor.submit(() -> outboundService.ship(request)));
        }

        int succeeded = 0;
        int insufficient = 0;
        for (Future<OutboundResult> future : futures) {
            try {
                future.get(20, TimeUnit.SECONDS);
                succeeded++;
            } catch (ExecutionException e) {
                // 재고 부족 말고 다른 예외(데드락 등)가 나면 테스트 실패
                assertThat(e.getCause()).isInstanceOf(BusinessException.class)
                        .extracting("errorCode").isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
                insufficient++;
            }
        }

        assertThat(succeeded).isEqualTo(20);
        assertThat(insufficient).isEqualTo(10);
        for (String sku : skus) {
            assertThat(currentStock(sku)).isZero();  // 정확히 0 (음수도, 남는 것도 없음)
        }
    }


    // ===== 도우미 =====

    // 입고 API로 테스트 재고를 만든다 (부품마다 같은 수량)
    private void receive(String referenceNo, List<String> skus, int quantity) {
        List<InboundItemRequest> items = skus.stream().map(sku -> new InboundItemRequest(sku, quantity)).toList();
        inboundService.receive(new InboundRequest(referenceNo, warehouse, "HQ001", null, items));
    }

    private OutboundRequest request(String referenceNo, String sku, int quantity) {
        return new OutboundRequest(referenceNo, warehouse, "HQ001", null, List.of(new OutboundItemRequest(sku, quantity)));
    }

    // 이번 실행 전용 번호 (예: OUT-CON-1a2b3c4d-001)
    private String ref(String name) {
        return refPrefix + name;
    }

    private int currentStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, sku);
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
