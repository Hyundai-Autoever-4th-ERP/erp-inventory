package erp.inventory.stock.application.dto.safety;

import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockStatus;

/*
 * S4. 안전재고 설정 결과. 바뀐 안전재고로 다시 계산한 상태(status)를 함께 내려준다
 * -> 화면은 다시 조회하지 않고 그 행의 배지(부족, 정상, 과잉)를 바로 바꿀 수 있다.
 */
public record SafetyStockResponse(
        String warehouseCode,
        String sku,
        int previousSafetyStock,  // 바꾸기 전 안전재고
        int safetyStock,          // 바꾼 안전재고
        int currentStock,
        int reservedStock,
        int availableStock,
        StockStatus status        // 바꾼 안전재고 기준 상태
) {

    public static SafetyStockResponse of(int previousSafetyStock, Stock stock) {
        return new SafetyStockResponse(
                stock.getWarehouseCode(),
                stock.getSku(),
                previousSafetyStock,
                stock.getSafetyStock(),
                stock.getCurrentStock(),
                stock.getReservedStock(),
                stock.getAvailableStock(),
                stock.getStatus());
    }
}
