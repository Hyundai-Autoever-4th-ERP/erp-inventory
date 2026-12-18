package erp.inventory.stock.application.dto.reservation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/*
 * 재고 예약 요청 본문 (Sales -> Inventory).
 * 형식 검사만 여기서 하고, 같은 sku 중복, 창고, 가용 재고 규칙은 서비스에서 검사한다.
 */
public record ReservationRequest(
        @NotBlank String referenceNo,       // 예약 번호 (예: 판매 주문 번호 SO-2026-0001). 예약 1건마다 고유
        @NotBlank String warehouseCode,     // 예약할 재고가 있는 창고 (활성 본사 창고만 허용 -> 서비스에서 검사)
        @NotBlank String performedBy,       // 예약한 직원 사번
        @NotEmpty List<@NotNull @Valid ReservationItemRequest> items
) {
}
