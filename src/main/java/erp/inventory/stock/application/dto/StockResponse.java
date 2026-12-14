package erp.inventory.stock.application.dto;

import erp.inventory.stock.domain.Stock;
import erp.inventory.stock.domain.StockStatus;

/*
 * 재고 응답. 가용 재고와 상태는 저장하지 않고 계산해서 내려준다.
 */
public record StockResponse(
        Long id,
        String sku,
        String warehouseCode,
        int currentStock,     // 현재고
        int reservedStock,    // 예약 재고
        int availableStock,   // 가용 재고 = 현재고 - 예약 재고
        int safetyStock,      // 안전 재고
        String location,      // 적치 위치 (없을 수 있음)
        StockStatus status    // OK / WARN / GONE
) {

    public static StockResponse from(Stock stock) {
        return new StockResponse(
                stock.getId(),
                stock.getSku(),
                stock.getWarehouseCode(),
                stock.getCurrentStock(),
                stock.getReservedStock(),
                stock.getAvailableStock(),
                stock.getSafetyStock(),
                stock.getLocation(),
                stock.getStatus());
    }
}
