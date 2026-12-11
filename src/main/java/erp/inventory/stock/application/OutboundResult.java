package erp.inventory.stock.application;


import erp.inventory.stock.application.dto.OutboundResponse;

/*
 * 출고 처리 결과. 서비스 -> 컨트롤러 전달용.
 * created: 이번 요청으로 처음 출고했으면 true(201), 이미 처리된 referenceNo면 false(200)
 */
public record OutboundResult(
        boolean created,
        OutboundResponse response
) {
}
