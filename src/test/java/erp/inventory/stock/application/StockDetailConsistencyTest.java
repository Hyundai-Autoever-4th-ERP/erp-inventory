package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.stock.application.dto.stock.StockResponse;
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

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;

/*
 * 재고 단건(S2): 수량, 상태와 최근 조정일을 같은 시점으로 읽는지 확인한다 (리뷰에서 재현한 상황).
 * 재고 조회가 끝난 직후, 최근 조정일을 조회하기 전에 다른 요청의 조정(+5)이 커밋되는 상황을 만든다.
 * - REPEATABLE_READ: 첫 쿼리(재고) 시점의 스냅샷을 끝까지 본다 -> 현재고 10, 부족, 조정 이력 없음 (같은 시점)
 * - READ COMMITTED(기본): 조정일 쿼리가 방금 커밋된 조정을 본다 -> 현재고 10인데 최근 조정일이 있음 (시점이 섞임)
 *
 * @Transactional을 붙이지 않는다 (ItemStockConsistencyTest와 같은 이유). 넣은 데이터는 @AfterEach에서 지운다.
 */
@SpringBootTest
class StockDetailConsistencyTest {

    private static final String SKU = "TEST-SNAPSHOT-S2";  // 테스트 전용 품번 (시드 데이터와 겹치지 않는다)
    private static final String WAREHOUSE = "WH-HQ-001";   // 시드 데이터의 본사 창고

    @Autowired
    private StockService stockService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean  // 진짜 저장소를 감싸서, 재고 조회 직후에 조정을 끼워 넣는다
    private StockRepository stockRepository;

    @MockitoBean
    private ItemClient itemClient;  // findBySku는 기본값(빈 Optional) -> 부품명 null

    private final AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");

    private Long stockId;

    @BeforeEach
    void setUp() {
        // 안전재고 12, 현재고 10 -> 부족(WARN). 조정 이력 없음
        stockId = jdbcTemplate.queryForObject("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 10, 0, 12) RETURNING id
                """, Long.class, SKU, WAREHOUSE);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM stock_movements WHERE sku = ?", SKU);
        jdbcTemplate.update("DELETE FROM stocks WHERE sku = ?", SKU);
    }

    @Test
    @DisplayName("재고와 최근 조정일 조회 사이에 조정이 커밋돼도 수량, 상태, 최근 조정일이 같은 시점 기준으로 나온다")
    void stockAndLastAdjustedAtFromSameSnapshot() throws Exception {
        // 재고 조회(진짜 저장소) 직후, 다른 요청의 조정을 커밋한다 (ItemStockConsistencyTest와 같은 방식)
        Answer<?> realRepository = mockingDetails(stockRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object stock = realRepository.answer(invocation);
            commitAdjustmentInAnotherThread();
            return stock;
        }).when(stockRepository).findById(stockId);

        StockResponse first = stockService.getStock(hqUser, stockId);
        assertThat(first.currentStock()).isEqualTo(10);
        assertThat(first.status()).isEqualTo(StockStatus.WARN);
        assertThat(first.lastAdjustedAt()).isNull();  // 조정 전 시점 -> 조정 시각이 없어야 한다

        // 다시 조회하면 조정 후 시점: 현재고 15, 정상, 조정 시각이 함께 보인다
        reset(stockRepository);  // 끼워 넣기 해제 (진짜 메서드만 실행)
        StockResponse second = stockService.getStock(hqUser, stockId);
        assertThat(second.currentStock()).isEqualTo(15);
        assertThat(second.status()).isEqualTo(StockStatus.OK);
        assertThat(second.lastAdjustedAt()).isNotNull();
    }

    // 다른 요청의 조정(현재고 +5, 조정 이력 +5)을 별도 스레드에서 한 트랜잭션으로 커밋하고 끝날 때까지 기다린다.
    // 같은 스레드에서 실행하면 JdbcTemplate이 서비스의 트랜잭션(같은 커넥션)에 합류해서 "다른 요청"이 되지 않는다.
    private void commitAdjustmentInAnotherThread() throws InterruptedException {
        AtomicReference<Exception> failure = new AtomicReference<>();
        Thread adjustment = new Thread(() -> {
            try {
                // UPDATE와 INSERT를 한 문장으로 묶어 함께 커밋한다 (실제 조정처럼 수량과 이력이 동시에 보이도록)
                jdbcTemplate.update("""
                        WITH updated AS (
                            UPDATE stocks SET current_stock = current_stock + 5
                            WHERE sku = ? AND warehouse_code = ?
                            RETURNING sku, warehouse_code
                        )
                        INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                        SELECT sku, warehouse_code, 5, 'ADJUST', 'ADJ-SNAPSHOT-1', 'TEST001', now() FROM updated
                        """, SKU, WAREHOUSE);
            } catch (Exception e) {
                failure.set(e);
            }
        });
        adjustment.start();
        adjustment.join();
        assertThat(failure.get()).isNull();  // 조정 자체가 실패하면 테스트가 의미 없으므로 확인
    }
}
