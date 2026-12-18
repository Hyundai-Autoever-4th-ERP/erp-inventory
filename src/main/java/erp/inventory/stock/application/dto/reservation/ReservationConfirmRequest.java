package erp.inventory.stock.application.dto.reservation;

import jakarta.validation.constraints.NotBlank;

/*
 * 예약 확정 요청 본문. 확정하면 OUTBOUND 이력이 남으므로 처리한 직원 사번(필수)과 이름(선택)을 받는다.
 */
public record ReservationConfirmRequest(
        @NotBlank String performedBy,       // 확정(출고) 처리한 직원 사번
        String performedByName              // 확정한 직원 이름 (선택. 이력 담당자 칸 표시용, 없으면 null)
) {
}
