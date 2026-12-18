package erp.inventory.stock.application.dto.outbound;


import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/*
 * 즉시 출고 요청 본문 (Sales -> Inventory).
 * 형식 검사만 여기서 하고, 같은 sku 중복, 창고, 가용 재고 규칙은 서비스에서 검사한다.
 */
public record OutboundRequest(
        @NotBlank String referenceNo,       // 출고 번호 (예: 판매 주문 번호 SO-2026-0001). 출고 1건마다 고유
        @NotBlank String warehouseCode,     // 출고 창고 코드 (활성 본사 창고만 허용 -> 서비스에서 검사)
        @NotBlank String performedBy,       // 처리한 직원 사번
        String performedByName,           // 처리한 직원 이름 (선택. 이력 담당자 칸 표시용, 없으면 null)
        @NotEmpty List<@NotNull @Valid OutboundItemRequest> items
) {
}
