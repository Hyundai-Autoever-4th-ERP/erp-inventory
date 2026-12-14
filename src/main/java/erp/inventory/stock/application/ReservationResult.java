package erp.inventory.stock.application;

import erp.inventory.stock.application.dto.ReservationResponse;

/*
 * 예약 처리 결과. 서비스 -> 컨트롤러 전달용.
 * created: 이번 요청으로 처음 예약했으면 true(201), 이미 예약된 referenceNo면 false(200)
 */
public record ReservationResult(
        boolean created,
        ReservationResponse response
) {
}
