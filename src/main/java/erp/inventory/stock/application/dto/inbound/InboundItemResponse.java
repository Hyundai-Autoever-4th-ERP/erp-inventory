package erp.inventory.stock.application.dto.inbound;

import erp.inventory.stock.domain.movement.StockMovement;

/*
 * 입고 응답의 부품별 항목.
 */
public record InboundItemResponse(
        String sku,
        int quantity
) {

    // 입고 이력 -> 응답 항목. 입고 이력의 변화량(+)이 곧 입고 수량이다.
    public static InboundItemResponse from(StockMovement movement) {
        return new InboundItemResponse(movement.getSku(), movement.getQuantityChange());
    }
}
