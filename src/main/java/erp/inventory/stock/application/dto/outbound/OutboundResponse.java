package erp.inventory.stock.application.dto.outbound;


import erp.inventory.stock.domain.movement.StockMovement;

import java.util.List;

/*
 * 즉시 출고 응답.
 * 입고와 마찬가지로 첫 요청(201)과 재요청(200)이 같은 본문이 되도록 저장된 출고 이력으로 만든다.
 */
public record OutboundResponse(
        String referenceNo,
        String warehouseCode,
        List<OutboundItemResponse> items
) {

    // 같은 referenceNo의 출고 이력 목록 -> 응답 (목록은 비어 있지 않아야 한다)
    public static OutboundResponse from(List<StockMovement> movements) {
        StockMovement first = movements.getFirst();
        List<OutboundItemResponse> items = movements.stream()
                .map(OutboundItemResponse::from)
                .toList();
        return new OutboundResponse(first.getReferenceNo(),
                first.getWarehouseCode(), items);
    }
}
