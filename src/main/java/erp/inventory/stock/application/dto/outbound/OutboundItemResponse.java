package erp.inventory.stock.application.dto.outbound;


import erp.inventory.stock.domain.movement.StockMovement;

/*
 * 출고 응답의 부품별 항목.
 */
public record OutboundItemResponse(
        String sku,
        int quantity
) {

    // 출고 이력 -> 응답 항목. 이력의 변화량은 음수(-5)이므로 부호를 바꿔 출고 수량(5)으로 내려준다.
    public static OutboundItemResponse from(StockMovement movement) {
        return new OutboundItemResponse(movement.getSku(), -movement.getQuantityChange());
    }
}
