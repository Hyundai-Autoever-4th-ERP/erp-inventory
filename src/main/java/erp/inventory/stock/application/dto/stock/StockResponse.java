package erp.inventory.stock.application.dto.stock;

import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockStatus;

import java.time.Instant;
import java.time.OffsetDateTime;

/*
 * 재고 응답 (재고 테이블의 한 행). 가용 재고와 상태는 저장하지 않고 계산해서 내려준다.
 */
public record StockResponse(
        Long id,
        String sku,
        String itemName,                 // 부품명 (Item 서비스). Item에 없는 sku면 null
        String warehouseCode,
        String warehouseName,            // 창고명 (화면에 코드와 함께 표시)
        int currentStock,                // 현재고
        int reservedStock,               // 예약 재고
        int availableStock,              // 가용 재고 = 현재고 - 예약 재고
        int safetyStock,                 // 안전 재고 (0 = 미설정, 화면은 "-")
        String location,                 // 적치 위치 (없을 수 있음)
        StockStatus status,              // GONE / WARN / OK / OVER
        OffsetDateTime lastAdjustedAt    // 최근 조정일 (한국 시간). 조정 이력이 없으면 null
) {

    public static StockResponse of(Stock stock, String itemName, String warehouseName, Instant lastAdjustedAt) {
        return new StockResponse(
                stock.getId(),
                stock.getSku(),
                itemName,
                stock.getWarehouseCode(),
                warehouseName,
                stock.getCurrentStock(),
                stock.getReservedStock(),
                stock.getAvailableStock(),
                stock.getSafetyStock(),
                stock.getLocation(),
                stock.getStatus(),
                (lastAdjustedAt == null) ? null : lastAdjustedAt.atZone(TimeZones.KST).toOffsetDateTime());
    }
}