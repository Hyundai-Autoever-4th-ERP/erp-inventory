package erp.inventory.stock.application;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.safety.SafetyStockRequest;
import erp.inventory.stock.application.dto.safety.SafetyStockResponse;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/*
 * 안전재고 설정 서비스 (S4).
 *
 * 외부 서비스(Item) 호출이 없고 DB만 쓰므로 메서드에 @Transactional을 붙인다.
 * 이미 있는 재고 행(창고 x 부품)의 안전재고만 바꾼다: 화면에서 재고 목록, 상세의 행을 골라 수정하므로 행은 항상 있다.
 * (없는 조합에 미리 안전재고를 정하는 기능은 범위 밖 -> 404)
 *
 * 락: 재고 행을 SELECT ... FOR UPDATE로 잠근 뒤 바꾼다.
 *   JPA는 변경 감지로 UPDATE할 때 바뀐 컬럼만이 아니라 모든 컬럼을 쓴다.
 *   잠그지 않으면, 동시에 들어온 입고, 출고, 조정이 현재고를 바꿔 커밋한 뒤에
 *   이 요청이 예전에 읽은 현재고를 다시 써서 그 변경을 지워 버린다 (갱신 손실).
 *   다른 재고 변경도 모두 같은 락을 잡으므로 순서대로 처리된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SafetyStockService {

    private final WarehouseRepository warehouseRepository;
    private final StockRepository stockRepository;

    @Transactional
    public SafetyStockResponse setSafetyStock(AuthUser loginUser, SafetyStockRequest request) {
        String warehouseCode = request.warehouseCode();
        String sku = request.sku();

        // 1. 창고 검사 + 공유 락 (조정 A1과 같은 방식: 설정이 끝날 때까지 창고 비활성화는 기다린다)
        //    없는 창고면 그 창고의 재고 행도 없으므로 404, 비활성 창고는 설정하지 않는다 -> 400
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.STOCK_NOT_FOUND));
        if (!warehouse.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_SAFETY_STOCK_WAREHOUSE);
        }

        // 2. 재고 행 비관적 락 (위 설명의 갱신 손실 방지). 없는 조합이면 404
        List<Stock> stocks = stockRepository.findAllForUpdate(warehouseCode, List.of(sku));
        if (stocks.isEmpty()) {
            throw new BusinessException(ErrorCode.STOCK_NOT_FOUND);
        }
        Stock stock = stocks.getFirst();

        // 3. 안전재고 변경 (변경 감지로 커밋 시 UPDATE). 같은 값이면 바뀌는 것 없이 200 (PUT은 여러 번 보내도 결과가 같다)
        int previous = stock.getSafetyStock();
        stock.changeSafetyStock(request.safetyStock());

        // 4. 기록: 재고 수량 변화가 아니라서 이동 이력(stock_movements)에는 남기지 않고 로그로 남긴다
        log.info("안전재고 설정 by={} warehouse={} sku={} ({} -> {}) status={}",
                loginUser.employeeId(), warehouseCode, sku, previous, stock.getSafetyStock(), stock.getStatus());
        return SafetyStockResponse.of(previous, stock);
    }
}
