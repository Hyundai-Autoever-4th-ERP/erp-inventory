package erp.inventory.stock.application.dto.reservation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/*
 * 예약 요청의 부품별 항목.
 */
public record ReservationItemRequest(
        @NotBlank String sku,                   // 부품 코드
        @NotNull @Positive Integer quantity     // 예약 수량
) {
}
