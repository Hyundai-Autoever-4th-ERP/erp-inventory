package erp.inventory.stock.application.dto.inbound;

import erp.inventory.stock.domain.movement.StockMovement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/*
 * 지점 입고 응답.
 * I1처럼 요청 값이 아니라 DB에 저장된 이력(출고 이력 + 지점 입고 이력)으로 만든다.
 * -> 첫 요청(201)과 재요청(200)의 응답이 같다 (멱등성).
 */
public record BranchInboundResponse(
        String referenceNo,
        String warehouseCode,   // 받은 지점 창고
        List<BranchInboundItemResponse> items
) {
    // outbounds: 출고 이력 (sku 순, 변화량 음수) / inbounds: 지점 입고 이력 (0개 받은 부품은 이력이 없다)
    public static BranchInboundResponse of(String referenceNo, String warehouseCode,
                                           List<StockMovement> outbounds, List<StockMovement> inbounds) {
        Map<String, Integer> receivedBySku = new HashMap<>();
        for (StockMovement inbound : inbounds) {
            receivedBySku.put(inbound.getSku(), inbound.getQuantityChange());
        }
        List<BranchInboundItemResponse> items = outbounds.stream()
                .map(outbound -> new BranchInboundItemResponse(
                        outbound.getSku(),
                        -outbound.getQuantityChange(),                       // 출고 이력은 음수 -> 출고 수량
                        receivedBySku.getOrDefault(outbound.getSku(), 0)))   // 이력이 없으면 0개 받음
                .toList();
        return new BranchInboundResponse(referenceNo, warehouseCode, items);
    }
}
