package erp.inventory.stock.application.dto.movement;

import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;

import java.time.OffsetDateTime;

/*
 * 재고 이동 이력 응답. 요구사항의 4요소: 누가(performedBy, performedByName), 언제(createdAt),
 * 무엇을(warehouseCode, sku, quantityChange), 왜(movementType, referenceNo)
 * 화면 표시용으로 부품명과 창고명을 함께 내려준다
 */
public record MovementResponse(
        Long id,
        String sku,
        String itemName,            // 부품명 (Item 서비스. Item에 없는 품번이면 null). 비활성 부품도 이름을 보여준다
        String warehouseCode,
        String warehouseName,       // 창고명. 비활성 창고도 이름을 보여준다 (이력은 과거 사실)
        MovementType movementType,  // INBOUND / OUTBOUND / ADJUST / TRANSFER
        int quantityChange,         // 변화량: 늘면 +, 줄면 -
        String referenceNo,         // 처리 번호 (구매/판매 주문 번호, INITIAL-STOCK 등)
        String performedBy,         // 처리한 직원 사번 (초기 재고는 SYSTEM)
        String performedByName,     // 처리한 직원 이름 (이동 시점 이름. 초기 재고는 "시스템", 모르면 null)
        AdjustmentReason reason,    // 조정 사유 (재고 조정만. 입고, 출고는 null)
        String memo,                // 조정 메모 (재고 조정만, 없을 수 있다)
        OffsetDateTime createdAt    // 한국 시간 (예: 2026-12-14T15:44:11.893+09:00)
) {

    public static MovementResponse of(StockMovement movement, String itemName, String warehouseName) {
        return new MovementResponse(
                movement.getId(),
                movement.getSku(),
                itemName,
                movement.getWarehouseCode(),
                warehouseName,
                movement.getMovementType(),
                movement.getQuantityChange(),
                movement.getReferenceNo(),
                movement.getPerformedBy(),
                movement.getPerformedByName(),
                movement.getReason(),
                movement.getMemo(),
                OffsetDateTime.ofInstant(movement.getCreatedAt(), TimeZones.KST));  // 시점 -> 한국 시간 표기
    }
}