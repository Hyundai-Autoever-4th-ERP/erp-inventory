package erp.inventory.stock.application;

import erp.inventory.stock.application.dto.BranchInboundResponse;

/*
 * 지점 입고 처리 결과. 서비스 -> 컨트롤러 전달용 (JSON으로 나가지 않는다).
 * created: 이번 요청으로 처음 반영했으면 true(201), 이미 처리된 번호면 false(200)
 */
public record BranchInboundResult(
        boolean created,
        BranchInboundResponse response
) {
}
