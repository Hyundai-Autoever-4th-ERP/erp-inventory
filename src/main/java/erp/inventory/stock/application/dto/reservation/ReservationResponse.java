package erp.inventory.stock.application.dto.reservation;

import erp.inventory.stock.domain.reservation.Reservation;
import erp.inventory.stock.domain.reservation.ReservationStatus;

import java.util.List;

/*
 * 재고 예약 응답 (I3, I4, I5 공통). 현재 예약 상태를 그대로 보여준다.
 * reservationId: 확정(I4)/해제(I5) 경로에 쓰는 값 -> Sales가 저장해 둔다.
 */
public record ReservationResponse(
        Long reservationId,
        String referenceNo,
        String warehouseCode,
        ReservationStatus status,
        List<ReservationItemResponse> items
) {
    public static ReservationResponse from(Reservation reservation) {
        List<ReservationItemResponse> items = reservation.getItems().stream()
                .map(ReservationItemResponse::from)
                .toList();
        return new ReservationResponse(reservation.getId(), reservation.getReferenceNo(),
                reservation.getWarehouseCode(), reservation.getStatus(), items);
    }
}
