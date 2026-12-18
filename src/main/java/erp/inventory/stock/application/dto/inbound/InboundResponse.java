package erp.inventory.stock.application.dto.inbound;

import erp.inventory.stock.domain.movement.StockMovement;
import java.util.List;

/*
 * 입고 반영 응답.
 * 첫 요청(201)과 같은 referenceNo 재요청(200)이 "같은 본문"을 돌려줘야 하므로(멱등성),
 * 요청 값이 아니라 DB에 저장된 입고 이력(StockMovement)으로 응답을 만든다.
 */
public record InboundResponse(
        String referenceNo,
        String warehouseCode,
        List<InboundItemResponse> items
) {

    // 같은 referenceNo의 입고 이력 목록 -> 응답 (목록은 비어 있지 않아야 한다)
    // referenceNo, warehouseCode는 모든 이력에 같으므로 첫 번째 이력에서 꺼낸다.
    public static InboundResponse from(List<StockMovement> movements) {
        StockMovement first = movements.getFirst();
        List<InboundItemResponse> items = movements.stream()
                .map(InboundItemResponse::from)       // 이력 하나 -> 응답 항목 하나
                .toList();
        return new InboundResponse(first.getReferenceNo(), first.getWarehouseCode(), items);
    }
}
