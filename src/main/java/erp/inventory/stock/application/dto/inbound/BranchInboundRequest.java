package erp.inventory.stock.application.dto.inbound;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/*
 * 지점 입고 요청 본문 (Sales -> Inventory). 출고 번호(referenceNo)는 URL 경로로 받는다.
 * 형식 검사만 여기서 하고, 출고 기록과 비교하는 규칙(받는 창고, 품목, 수량)은 서비스에서 검사한다.
 */
public record BranchInboundRequest(
        @NotBlank String receivingWarehouseCode,  // 받는 지점 창고 코드
        @NotBlank String performedBy,             // 입고를 확인한 직원 사번
        String performedByName,           // 처리한 직원 이름 (선택. 이력 담당자 칸 표시용, 없으면 null)
        @NotEmpty List<@NotNull @Valid BranchInboundItemRequest> items  // 출고된 부품마다 한 줄 (못 받은 부품은 0)
) {
}
