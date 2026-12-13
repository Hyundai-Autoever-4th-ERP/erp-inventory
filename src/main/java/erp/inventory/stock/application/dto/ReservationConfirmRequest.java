package erp.inventory.stock.application.dto;

import jakarta.validation.constraints.NotBlank;

/*
 * 예약 확정 요청 본문. 확정하면 OUTBOUND 이력이 남으므로 처리한 직원 사번이 필요하다.
 */
public record ReservationConfirmRequest(
        @NotBlank String performedBy        // 확정(출고) 처리한 직원 사번
) {
}
