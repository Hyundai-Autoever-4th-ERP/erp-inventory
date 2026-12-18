package erp.inventory.stock.application.dto.outbound;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/*
 * 출고 요청의 부품별 항목.
 */
public record OutboundItemRequest(
        @NotBlank String sku,                   // 부품 코드
        @NotNull @Positive Integer quantity     // 출고 수량 (양수로 보낸다. 이력에는 음수로 기록)
) {
}
