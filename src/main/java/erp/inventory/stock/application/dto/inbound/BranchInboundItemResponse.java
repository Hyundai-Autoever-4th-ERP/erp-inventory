package erp.inventory.stock.application.dto.inbound;

/*
 * 지점 입고 응답의 부품별 항목: 출고 수량과 실수령량을 함께 보여 준다.
 */
public record BranchInboundItemResponse(
        String sku,
        int shippedQuantity,    // 본사에서 출고한 수량
        int receivedQuantity    // 지점이 실제로 받은 수량
) {
}
