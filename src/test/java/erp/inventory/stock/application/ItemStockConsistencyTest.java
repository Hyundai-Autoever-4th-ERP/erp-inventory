package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.stock.application.dto.stock.ItemStockResponse;
import erp.inventory.stock.domain.stock.StockRepository;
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
 * 부품 상세(S3): 재고와 최근 이동을 같은 시점으로 읽는지 확인한다.
 * 재고 조회가 끝난 직후, 최근 이동을 조회하기 전에 다른 요청의 입고(+5)가 커밋되는 상황을 만든다.
 * - REPEATABLE_READ: 첫 쿼리(재고) 시점의 스냅샷을 끝까지 본다 -> 현재고 10, 최근 이동에 +5 없음 (같은 시점)
 * - READ COMMITTED(기본): 이동 쿼리가 방금 커밋된 +5를 본다 -> 현재고 10인데 최근 이동에 +5 (시점이 섞임)
 *
 * @Transactional을 붙이지 않는다: 테스트 트랜잭션 안에서 실행하면 서비스가 그 트랜잭션에 합류해서
 * 격리 수준을 정할 수 없고, 다른 스레드의 입고도 테스트 데이터를 볼 수 없다. 대신 넣은 데이터는 @AfterEach에서 지운다.
 */
@SpringBootTest
class ItemStockConsistencyTest {

    private static final String SKU = "TEST-SNAPSHOT-A";  // 테스트 전용 품번 (시드 데이터와 겹치지 않는다)
    private static final String WAREHOUSE = "WH-HQ-001";  // 시드 데이터의 본사 창고

    @Autowired
    private StockService stockService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean  // 진짜 저장소를 감싸서, 재고 조회 직후에 입고를 끼워 넣는다
    private StockRepository stockRepository;

    @MockitoBean
    private ItemClient itemClient;  // findBySku는 기본값(빈 Optional) -> 부품 정보는 null

    private final AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 10, 0, 0)
                """, SKU, WAREHOUSE);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM stock_movements WHERE sku = ?", SKU);
        jdbcTemplate.update("DELETE FROM stocks WHERE sku = ?", SKU);
    }

    @Test
    @DisplayName("재고와 최근 이동 조회 사이에 입고가 커밋돼도 같은 시점 기준으로 응답한다")
    void stocksAndMovementsFromSameSnapshot() throws Exception {
        // 재고 조회(진짜 저장소) 직후, 다른 요청의 입고를 커밋한다
        // 저장소는 인터페이스(JDK 프록시)라 callRealMethod()를 쓸 수 없다.
        // 대신 스프링이 스파이를 만들 때 넣어 둔 기본 동작(진짜 저장소로 위임)을 호출한다.
        Answer<?> realRepository = mockingDetails(stockRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object stocks = realRepository.answer(invocation);
            commitInboundInAnotherThread();
            return stocks;
        }).when(stockRepository).findAllBySkuOrderByWarehouseCodeAsc(SKU);

        ItemStockResponse first = stockService.getItemStocks(hqUser, SKU);
        assertThat(first.totalCurrentStock()).isEqualTo(10);
        assertThat(first.recentMovements()).isEmpty();  // 입고 전 시점 -> +5가 없어야 한다

        // 다시 조회하면 입고 후 시점: 현재고 15와 +5 이력이 함께 보인다
        reset(stockRepository);  // 끼워 넣기 해제 (진짜 메서드만 실행)
        ItemStockResponse second = stockService.getItemStocks(hqUser, SKU);
        assertThat(second.totalCurrentStock()).isEqualTo(15);
        assertThat(second.recentMovements())
                .extracting(ItemStockResponse.RecentMovement::quantityChange)
                .containsExactly(5);
    }

    // 다른 요청의 입고(현재고 +5, 이력 +5)를 별도 스레드에서 커밋하고 끝날 때까지 기다린다.
    // 같은 스레드에서 실행하면 JdbcTemplate이 서비스의 트랜잭션(같은 커넥션)에 합류해서 "다른 요청"이 되지 않는다.
    private void commitInboundInAnotherThread() throws InterruptedException {
        AtomicReference<Exception> failure = new AtomicReference<>();
        Thread inbound = new Thread(() -> {
            try {
                jdbcTemplate.update("""
                        UPDATE stocks SET current_stock = current_stock + 5 WHERE sku = ? AND warehouse_code = ?
                        """, SKU, WAREHOUSE);
                jdbcTemplate.update("""
                        INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                        VALUES (?, ?, 5, 'INBOUND', 'PO-SNAPSHOT-1', 'TEST001', now())
                        """, SKU, WAREHOUSE);
            } catch (Exception e) {
                failure.set(e);
            }
        });
        inbound.start();
        inbound.join();
        assertThat(failure.get()).isNull();  // 입고 자체가 실패하면 테스트가 의미 없으므로 확인
    }
}