package erp.inventory.stock.application.dto.inbound;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/*
 * 입고 반영 요청 본문 (Procurement -> Inventory).
 * 컨트롤러에서 @Valid를 붙이면 아래 규칙을 검사하고, 위반하면 400 INVALID_INPUT_VALUE.
 *
 * 형식 검사(빈 값, 양수 등)만 여기서 한다.
 * 여러 값을 비교하거나 DB를 봐야 하는 규칙(같은 sku 중복, 활성 본사 창고인지)은 서비스에서 검사한다.
 */
public record InboundRequest(
        @NotBlank String referenceNo,    // 입고 처리 번호. 입고 1건마다 고유 (중복 요청 판별 키)
        @NotBlank String warehouseCode,  // 입고 창고 코드 (활성 본사 창고만 허용 -> 서비스에서 검사)
        @NotBlank String performedBy,    // 처리한 직원 사번
        String performedByName,           // 처리한 직원 이름 (선택. 이력 담당자 칸 표시용, 없으면 null)

        // @NotEmpty: null과 빈 목록([]) 모두 거부
        // List<@NotNull @Valid ...>: 목록 "안의 각 원소"에 규칙 적용
        //   - @NotNull: [null] 같은 원소 거부
        //   - @Valid: 각 원소(InboundItemRequest)의 필드 규칙까지 검사 (없으면 sku 공백도 통과됨)
        @NotEmpty List<@NotNull @Valid InboundItemRequest> items
) {
}
