package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.auth.TenancyType;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.adjustment.AdjustmentRequest;
import erp.inventory.stock.application.dto.movement.MovementSearchRequest;
import erp.inventory.stock.application.dto.stock.StockSearchRequest;
import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import erp.inventory.stock.domain.adjustment.AdjustmentType;
import erp.inventory.stock.domain.stock.StockRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

/*
 * Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않은지 확인한다.
 *
 * 커넥션 풀을 1개로 줄이고(기다리는 시간 250ms), Item 호출 중에 그 커넥션을 얻어 본다.
 *   - 서비스가 커넥션을 잡은 채로 Item을 부르면 -> 풀이 비어 있어 250ms 뒤 예외 (리뷰에서 재현한 상황)
 *   - 커넥션을 놓은 상태로 Item을 부르면 -> 바로 얻을 수 있다
 * @Transactional을 붙이지 않는다: 테스트 트랜잭션이 커넥션을 잡고 있으면 확인할 수 없다. (조회만 하므로 남는 데이터도 없다)
 */
@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.datasource.hikari.connection-timeout=250"   // Hikari가 허용하는 최솟값
})
class StockServiceConnectionTest {

    @Autowired
    private StockService stockService;

    @Autowired
    private AdjustmentService adjustmentService;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MovementService movementService;

    @Autowired
    private StockRepository stockRepository;

    @MockitoBean
    private ItemClient itemClient;

    @Test
    @DisplayName("재고 목록: Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않다 (커넥션 1개로 다른 요청이 얻을 수 있다)")
    void getStocksReleasesConnectionWhileCallingItem() {
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findAll()).willAnswer(invocation -> {
            result.set(tryGetConnection());  // Item 응답을 기다리는 시점에 다른 요청이 커넥션을 얻을 수 있는가
            return List.of(new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true));
        });

        AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");
        stockService.getStocks(hqUser, new StockSearchRequest(null, null, null, null, null, null, null));

        assertThat(result.get()).isEqualTo("connected");
    }

    @Test
    @DisplayName("재고 이동 이력: Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않다")
    void getMovementsReleasesConnectionWhileCallingItem() {
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findAll()).willAnswer(invocation -> {
            result.set(tryGetConnection());
            return List.of(new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true));
        });

        AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");
        movementService.getMovements(hqUser,
                new MovementSearchRequest(null, null, null, null, null, null, null, null, null, null, null));

        assertThat(result.get()).isEqualTo("connected");
    }

    @Test
    @DisplayName("재고 KPI: Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않다")
    void getSummaryReleasesConnectionWhileCallingItem() {
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findAll()).willAnswer(invocation -> {
            result.set(tryGetConnection());
            return List.of(new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true));
        });

        AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");
        stockService.getSummary(hqUser);

        assertThat(result.get()).isEqualTo("connected");
    }

    @Test
    @DisplayName("부품 상세: Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않다")
    void getItemStocksReleasesConnectionWhileCallingItem() {
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findBySku("OIL-FLT-001")).willAnswer(invocation -> {
            result.set(tryGetConnection());
            return Optional.of(new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true));
        });

        AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");
        stockService.getItemStocks(hqUser, "OIL-FLT-001");  // 시드 데이터에 있는 품번

        assertThat(result.get()).isEqualTo("connected");
    }

    @Test
    @DisplayName("재고 단건: Item 응답을 기다리는 동안 DB 커넥션을 잡고 있지 않다")
    void getStockReleasesConnectionWhileCallingItem() {
        Long stockId = stockRepository.findByWarehouseCodeAndSku("WH-HQ-001", "OIL-FLT-001").orElseThrow().getId();  // 시드 데이터
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findBySku("OIL-FLT-001")).willAnswer(invocation -> {
            result.set(tryGetConnection());
            return Optional.of(new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true));
        });

        AuthUser hqUser = new AuthUser("TEST001", "테스터", Role.HQ_STAFF, TenancyType.HQ, "HQ");
        stockService.getStock(hqUser, stockId);

        assertThat(result.get()).isEqualTo("connected");
    }

    @Test
    @DisplayName("재고 조정: Item 확인을 기다리는 동안 DB 커넥션을 잡고 있지 않다")
    void adjustReleasesConnectionWhileCallingItem() {
        AtomicReference<String> result = new AtomicReference<>();
        given(itemClient.findBySku("OIL-FLT-001")).willAnswer(invocation -> {
            result.set(tryGetConnection());
            // 확인만 하고 Item 장애로 끝낸다 -> 조정이 DB까지 가지 않으므로 시드 데이터가 바뀌지 않는다
            throw new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
        });

        AuthUser manager = new AuthUser("TEST001", "테스터", Role.HQ_MANAGER, TenancyType.HQ, "HQ");
        assertThatThrownBy(() -> adjustmentService.adjust(manager,
                new AdjustmentRequest("CONNECTION-TEST", "WH-HQ-001", "OIL-FLT-001", AdjustmentType.INCREASE, 1, 0, AdjustmentReason.OTHER, "커넥션 확인")))
                .isInstanceOf(BusinessException.class);

        assertThat(result.get()).isEqualTo("connected");
    }

    private String tryGetConnection() {
        try (Connection connection = dataSource.getConnection()) {
            return "connected";
        } catch (SQLException e) {
            return "timeout: " + e.getMessage();
        }
    }
}
