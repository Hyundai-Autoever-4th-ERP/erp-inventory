package erp.inventory.stock.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.inbound.InboundItemRequest;
import erp.inventory.stock.application.dto.inbound.InboundRequest;
import erp.inventory.stock.application.dto.reservation.ReservationConfirmRequest;
import erp.inventory.stock.application.dto.reservation.ReservationItemRequest;
import erp.inventory.stock.application.dto.reservation.ReservationRequest;
import erp.inventory.stock.application.dto.reservation.ReservationResult;
import erp.inventory.stock.domain.reservation.ReservationStatus;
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
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*
 * 재고 예약 동시성 테스트. (출고 동시성 테스트와 같은 방식: 실제 커밋 + 실행 전용 창고/번호 + SQL 정리)
 */
@SpringBootTest
public class ReservationConcurrencyTest {

    // JUnit은 테스트 메서드마다 인스턴스를 새로 만든다 -> 테스트(실행)마다 다른 값
    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private final String warehouse = "WH-TEST-" + runId;      // 이번 실행 전용 창고
    private final String refPrefix = "RSV-CON-" + runId + "-"; // 이번 실행의 입고/예약 번호 접두사

    @Autowired
    private ReservationService reservationService;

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
                warehouse, "예약 테스트 본사", WarehouseType.HQ, "서울", null));
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
        // 이번 실행이 만든 데이터만 지운다 (FK 순서: 예약 항목 -> 예약, 이력 -> 재고 -> 창고)
        jdbcTemplate.update("""
                DELETE FROM reservation_items
                WHERE reservation_id IN (SELECT id FROM reservations WHERE warehouse_code = ?)
                """, warehouse);
        jdbcTemplate.update("DELETE FROM reservations WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM inbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");
        jdbcTemplate.update("DELETE FROM outbound_receipts WHERE reference_no LIKE ?", refPrefix + "%");
        jdbcTemplate.update("DELETE FROM stock_movements WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM stocks WHERE warehouse_code = ?", warehouse);
        jdbcTemplate.update("DELETE FROM warehouses WHERE code = ?", warehouse);
    }

    @Test
    @DisplayName("일부 품목의 예약 수량이 부족하면 전체 출고를 롤백하고 복구 후 한 번만 반영한다")
    void atomicConfirmation() {
        receive(ref("IN-MIX"), List.of("PART-A", "PART-B"), 10);
        long id = reservationService.reserve(new ReservationRequest(ref("MIX"), warehouse, "HQ001", List.of(
                new ReservationItemRequest("PART-B", 2), new ReservationItemRequest("PART-A", 3))))
                .response().reservationId();
        ReservationConfirmRequest confirm = new ReservationConfirmRequest("HQ001", null);
        String update = "UPDATE stocks SET reserved_stock = ? WHERE warehouse_code = ? AND sku = 'PART-B'";
        jdbcTemplate.update(update, 1, warehouse);
        assertThatThrownBy(() -> reservationService.confirm(id, confirm)).isInstanceOf(IllegalStateException.class);
        assertThat(currentStock("PART-A")).isEqualTo(10);
        assertThat(reservedStock("PART-A")).isEqualTo(3);

        jdbcTemplate.update(update, 2, warehouse);
        reservationService.confirm(id, confirm);
        reservationService.confirm(id, confirm);
        assertThat(currentStock("PART-A")).isEqualTo(7);
        assertThat(currentStock("PART-B")).isEqualTo(8);
        assertThat(reservedStock("PART-A")).isZero();
        assertThat(reservedStock("PART-B")).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ? AND movement_type = 'OUTBOUND'",
                Integer.class, ref("MIX"))).isEqualTo(2);
    }

    @Test
    @DisplayName("가용 10개에 7개 예약 두 건이 동시에 오면 뒤 요청은 기다렸다가 재고 부족으로 거부된다")
    void concurrentReservationsCompeteForStock() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        receive(ref("IN-1"), List.of("PART-A"), 10);

        Future<ReservationResult> second = transactionTemplate.execute(status -> {
            // 예약 A: 7개. 아직 커밋 전 (재고 행 락을 잡은 상태)
            reservationService.reserve(request(ref("001"), "PART-A", 7));

            // 예약 B: 7개 (다른 스레드)
            Future<ReservationResult> future = executor.submit(
                    () -> reservationService.reserve(request(ref("002"), "PART-A", 7)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 재고 행 락 때문에 기다리는 중
            return future;
        });  // A 커밋 -> B는 가용 3을 보고 판단

        assertThatThrownBy(() -> second.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INSUFFICIENT_STOCK);
        assertThat(reservedStock("PART-A")).isEqualTo(7);
    }

    @Test
    @DisplayName("같은 referenceNo 예약 두 건이 동시에 오면 한 번만 예약되고 뒤 요청은 처음 결과를 돌려받는다")
    void concurrentRetryWithSameReferenceNo() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        receive(ref("IN-2"), List.of("PART-B"), 10);

        Future<ReservationResult> retry = transactionTemplate.execute(status -> {
            reservationService.reserve(request(ref("003"), "PART-B", 4));

            // 응답을 못 받았다고 생각한 호출자의 재시도 (같은 번호, 같은 내용)
            Future<ReservationResult> future = executor.submit(
                    () -> reservationService.reserve(request(ref("003"), "PART-B", 4)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 예약 번호 선점(INSERT)에서 기다리는 중
            return future;
        });

        ReservationResult result = retry.get(5, TimeUnit.SECONDS);
        assertThat(result.created()).isFalse();
        assertThat(result.response().status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(reservedStock("PART-B")).isEqualTo(4);  // 두 번 예약되지 않음
    }

    @Test
    @DisplayName("같은 예약에 확정과 해제가 동시에 오면 먼저 온 쪽만 반영되고 뒤 요청은 409로 거부된다")
    void confirmAndCancelRace() throws Exception {
        executor = Executors.newSingleThreadExecutor();
        receive(ref("IN-3"), List.of("PART-C"), 10);
        long id = reservationService.reserve(request(ref("004"), "PART-C", 7)).response().reservationId();

        Future<?> cancel = transactionTemplate.execute(status -> {
            // 확정: 아직 커밋 전 (예약 행 락을 잡은 상태)
            reservationService.confirm(id, new ReservationConfirmRequest("HQ001", null));

            // 해제 (다른 스레드)
            Future<?> future = executor.submit(() -> reservationService.cancel(id));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // 해제는 예약 행 락(FOR UPDATE) 때문에 기다리는 중
            return future;
        });  // 확정 커밋 -> 해제는 CONFIRMED 상태를 보고 판단

        assertThatThrownBy(() -> cancel.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_RESERVATION_STATUS);
        assertThat(currentStock("PART-C")).isEqualTo(3);  // 확정만 반영
        assertThat(reservedStock("PART-C")).isZero();      // 확정으로 0이 됐고, 해제는 반영되지 않았다
    }

    @Test
    @DisplayName("가용 재고보다 많은 예약이 동시에 몰려도 가용만큼만 성공하고 예약 재고가 현재고를 넘지 않는다")
    void manyConcurrentReservationsNeverOverReserve() throws Exception {
        executor = Executors.newFixedThreadPool(8);
        List<String> skus = List.of("PART-D", "PART-E", "PART-F");
        receive(ref("IN-4"), skus, 20);  // 부품마다 20개

        int requestCount = 30;  // 부품마다 1개씩 30건 -> 20건만 성공해야 한다
        List<Future<ReservationResult>> futures = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            List<String> shuffled = new ArrayList<>(skus);
            Collections.shuffle(shuffled, new Random(i));  // 요청마다 부품 순서를 섞는다 (데드락 확인)
            List<ReservationItemRequest> items = shuffled.stream()
                    .map(sku -> new ReservationItemRequest(sku, 1))
                    .toList();
            ReservationRequest request = new ReservationRequest(ref("MANY-" + i), warehouse, "HQ001", items);
            futures.add(executor.submit(() -> reservationService.reserve(request)));
        }

        int succeeded = 0;
        int insufficient = 0;
        for (Future<ReservationResult> future : futures) {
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
            assertThat(reservedStock(sku)).isEqualTo(20);  // 정확히 현재고만큼 (넘지도, 남지도 않음)
        }
    }


    // ===== 도우미 =====

    private String ref(String name) {
        return refPrefix + name;
    }

    private void receive(String referenceNo, List<String> skus, int quantity) {
        List<InboundItemRequest> items = skus.stream().map(sku -> new InboundItemRequest(sku, quantity)).toList();
        inboundService.receive(new InboundRequest(referenceNo, warehouse, "HQ001", null, items));
    }

    private ReservationRequest request(String referenceNo, String sku, int quantity) {
        return new ReservationRequest(referenceNo, warehouse, "HQ001", List.of(new ReservationItemRequest(sku, quantity)));
    }

    private int currentStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, sku);
    }

    private int reservedStock(String sku) {
        return jdbcTemplate.queryForObject(
                "SELECT reserved_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouse, sku);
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
