package erp.inventory.stock.application;

import erp.inventory.stock.application.dto.AdjustmentResponse;

/*
 * 재고 조정 처리 결과 (InboundResult와 같은 형태).
 * created: true면 이번 요청이 처음 반영됨(201), false면 같은 요청 키의 재요청이라 기존 결과(200)
 */
public record AdjustmentResult(
        boolean created,
        AdjustmentResponse response
) {
}
