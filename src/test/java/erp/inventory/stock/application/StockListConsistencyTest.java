package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.stock.application.dto.stock.StockResponse;
import erp.inventory.stock.application.dto.stock.StockSearchRequest;
import erp.inventory.stock.application.dto.stock.StockSummaryResponse;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.stock.domain.stock.StockStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;

/*
 * 재고 목록(S1), 재고 KPI: 재고 행과 조정 이력을 같은 시점으로 읽는지 확인한다.
 * 다른 요청의 조정(+5)이 끼어드는 시점 두 가지를 만든다.
 * 1. 재고 행 조회가 끝난 직후, 조정 이력을 조회하기 전
 *    - REPEATABLE_READ: 첫 쿼리(재고 행) 시점의 스냅샷을 끝까지 본다 -> 조정 전 값으로 일관된다
 *    - READ COMMITTED(기본): 조정 이력 쿼리가 방금 커밋된 조정을 본다 -> 수량은 조정 전, 조정 이력은 조정 후
 * 2. (KPI) 요청은 시작했지만 첫 재고 행 조회 직전
 *    - 스냅샷에 조정이 보이므로 부족 건수와 최근 조정 건수 모두 조정 후 값이어야 한다
 *    - 집계 기준 시각을 첫 조회 전에 정하면, 조정 이력 시각이 기준 시각보다 늦어 건수에서만 빠진다
 *
 * @Transactional을 붙이지 않는다 (ItemStockConsistencyTest와 같은 이유). 넣은 데이터는 @AfterEach에서 지운다.
 */
@SpringBootTest
class StockListConsistencyTest {

    private static final String SKU = "TEST-SNAPSHOT-S1";  // 테스트 전용 품번 (시드 데이터와 겹치지 않는다)
    private static final String WAREHOUSE = "WH-HQ-001";   // 시드 데이터의 본사 창고

    @Autowired
    private StockService stockService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean  // 진짜 저장소를 감싸서, 재고 행 조회 직후에 조정을 끼워 넣는다
    private StockRepository stockRepository;

    @MockitoBean
    private ItemClient itemClient;  // findAll은 기본값(빈 목록) -> 부품명 null, 활성 부품 없음

    private final AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");

    @BeforeEach
    void setUp() {
        // 안전재고 12, 현재고 10 -> 부족(WARN). 조정 이력 없음
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 10, 0, 12)
                """, SKU, WAREHOUSE);
        given(itemClient.findAll()).willReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM stock_movements WHERE sku = ?", SKU);
        jdbcTemplate.update("DELETE FROM stocks WHERE sku = ?", SKU);
    }

    @Test
    @DisplayName("재고 목록: 재고 행과 최근 조정일 조회 사이에 조정이 커밋돼도 같은 시점 기준으로 나온다")
    void listRowFromSameSnapshot() throws Exception {
        StockSearchRequest request = new StockSearchRequest(SKU, List.of(WAREHOUSE), null, null, null, null, null);
        injectAdjustment(true, 60, () -> stockRepository.findAllByWarehouseCodeIn(List.of(WAREHOUSE)));

        StockResponse first = stockService.getStocks(hqUser, request).content().getFirst();
        assertThat(first.currentStock()).isEqualTo(10);
        assertThat(first.status()).isEqualTo(StockStatus.WARN);
        assertThat(first.lastAdjustedAt()).isNull();  // 조정 전 시점 -> 조정 시각이 없어야 한다

        reset(stockRepository);  // 끼워 넣기 해제
        StockResponse second = stockService.getStocks(hqUser, request).content().getFirst();
        assertThat(second.currentStock()).isEqualTo(15);
        assertThat(second.status()).isEqualTo(StockStatus.OK);
        assertThat(second.lastAdjustedAt()).isNotNull();
    }

    @Test
    @DisplayName("재고 KPI: 재고 행과 최근 조정 건수 조회 사이에 조정이 커밋돼도 같은 시점 기준으로 센다")
    void summaryFromSameSnapshot() throws Exception {
        long before = stockService.getSummary(hqUser).recentAdjustmentCount();
        injectAdjustment(true, 60, () -> stockRepository.findAll());

        assertThat(stockService.getSummary(hqUser).recentAdjustmentCount()).isEqualTo(before);  // 조정 전 시점

        reset(stockRepository);
        assertThat(stockService.getSummary(hqUser).recentAdjustmentCount()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("재고 KPI: 첫 재고 행 조회 직전에 조정이 커밋되면 첫 응답부터 부족 건수와 조정 건수가 함께 바뀐다")
    void summaryCountsAdjustmentCommittedBeforeFirstRead() throws Exception {
        StockSummaryResponse before = stockService.getSummary(hqUser);
        // 이력 시각은 지금(커밋 시점): getSummary가 시작된 뒤에 기록된 조정
        injectAdjustment(false, 0, () -> stockRepository.findAll());

        StockSummaryResponse first = stockService.getSummary(hqUser);
        assertThat(first.lowStockCount()).isEqualTo(before.lowStockCount() - 1);              // 10 -> 15, 부족 해소
        assertThat(first.recentAdjustmentCount()).isEqualTo(before.recentAdjustmentCount() + 1);  // 같은 응답에서 조정도 1건

        reset(stockRepository);
        StockSummaryResponse second = stockService.getSummary(hqUser);
        assertThat(second.lowStockCount()).isEqualTo(first.lowStockCount());
        assertThat(second.recentAdjustmentCount()).isEqualTo(first.recentAdjustmentCount());
    }

    // stockCall에 해당하는 진짜 조회의 직후(afterRealCall=true) 또는 직전(false)에
    // 다른 요청의 조정을 커밋하도록 스파이를 설정한다. 조정 이력 시각은 secondsAgo초 전
    // (저장소는 인터페이스라 callRealMethod() 대신 스파이의 기본 동작 = 진짜 저장소로 위임을 호출한다)
    private void injectAdjustment(boolean afterRealCall, int secondsAgo, Runnable stockCall) {
        Answer<?> realRepository = mockingDetails(stockRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            if (!afterRealCall) {
                commitAdjustmentInAnotherThread(secondsAgo);
            }
            Object result = realRepository.answer(invocation);
            if (afterRealCall) {
                commitAdjustmentInAnotherThread(secondsAgo);
            }
            return result;
        }).when(stockRepository);
        stockCall.run();  // doAnswer(...).when(spy) 다음의 호출이 끼워 넣을 메서드가 된다
    }

    // 다른 요청의 조정(현재고 +5, 조정 이력 +5)을 별도 스레드에서 한 문장으로 커밋하고 끝날 때까지 기다린다.
    // 이력 시각은 secondsAgo초 전.
    // 재고 행 조회 "뒤"에 끼워 넣는 경우는 1분 전으로 넣는다: 지금 시각으로 넣으면 KPI 기준 시각보다 늦어
    // 격리 수준과 상관없이 빠지므로, 격리 수준을 확인하는 테스트가 의미 없어진다.
    private void commitAdjustmentInAnotherThread(int secondsAgo) throws InterruptedException {
        AtomicReference<Exception> failure = new AtomicReference<>();
        Thread adjustment = new Thread(() -> {
            try {
                jdbcTemplate.update("""
                        WITH updated AS (
                            UPDATE stocks SET current_stock = current_stock + 5
                            WHERE sku = ? AND warehouse_code = ?
                            RETURNING sku, warehouse_code
                        )
                        INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                        SELECT sku, warehouse_code, 5, 'ADJUST', 'ADJ-SNAPSHOT-S1', 'TEST001', now() - make_interval(secs => ?) FROM updated
                        """, SKU, WAREHOUSE, secondsAgo);
            } catch (Exception e) {
                failure.set(e);
            }
        });
        adjustment.start();
        adjustment.join();
        assertThat(failure.get()).isNull();
    }
}
