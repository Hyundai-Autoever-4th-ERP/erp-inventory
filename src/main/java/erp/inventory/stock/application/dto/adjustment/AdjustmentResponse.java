package erp.inventory.stock.application.dto.adjustment;

import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import erp.inventory.stock.domain.adjustment.AdjustmentType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockStatus;

import java.time.OffsetDateTime;

/*
 * A1. 재고 조정 결과: 남긴 이력(조정 번호, 변화량, 사유, 메모) + 조정 전후 재고.
 * 화면은 이 응답으로 IV-01의 해당 행과 상세 패널 숫자를 바로 바꿀 수 있다.
 */
public record AdjustmentResponse(
        String adjustmentNo,        // 조정 번호 (이력의 referenceNo. M1에서 이 번호로 찾을 수 있다)
        String warehouseCode,
        String sku,
        AdjustmentType type,
        AdjustmentReason reason,
        String memo,
        int previousStock,          // 조정 전 현재고
        int quantityChange,         // 실제 변화량 (+/-). 실사 보정은 최종 수량 - 조정 전
        int currentStock,           // 조정 후 현재고
        int reservedStock,
        int availableStock,         // 조정 후 가용 재고
        StockStatus status,         // 조정 후 상태 (GONE, WARN, OK, OVER)
        String performedBy,         // 처리한 직원 사번
        OffsetDateTime createdAt    // 한국 시간
) {

    // previousStock: 조정 전 현재고 (처음 요청은 잠근 재고 행의 값, 재요청은 처리 기록의 expectedCurrentStock)
    // 재고 숫자(currentStock, reservedStock, availableStock, status)는 stock의 지금 값이다
    public static AdjustmentResponse of(AdjustmentType type, int previousStock, StockMovement movement, Stock stock) {
        return new AdjustmentResponse(
                movement.getReferenceNo(),
                movement.getWarehouseCode(),
                movement.getSku(),
                type,
                movement.getReason(),
                movement.getMemo(),
                previousStock,
                movement.getQuantityChange(),
                stock.getCurrentStock(),
                stock.getReservedStock(),
                stock.getAvailableStock(),
                stock.getStatus(),
                movement.getPerformedBy(),
                OffsetDateTime.ofInstant(movement.getCreatedAt(), TimeZones.KST));
    }
}
