package erp.inventory.stock.application.dto.inbound;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/*
 * 지점 입고 요청의 부품별 항목.
 */
public record BranchInboundItemRequest(
        @NotBlank String sku,                                // 부품 코드
        @NotNull @PositiveOrZero Integer receivedQuantity    // 실수령량. 0 허용(전량 파손 등), 누락과 음수 거부
) {
}
