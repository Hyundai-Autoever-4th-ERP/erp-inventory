package erp.inventory.stock.application.dto.inbound;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/*
 * 입고 요청의 부품별 항목.
 */
public record InboundItemRequest(
        @NotBlank String sku,                   // 부품 코드
        @NotNull @Positive Integer quantity     // 입고 수량. 누락(null), 0, 음수 거부
) {
}
