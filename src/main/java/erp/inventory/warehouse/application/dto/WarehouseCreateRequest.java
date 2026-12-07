package erp.inventory.warehouse.application.dto;

import erp.inventory.warehouse.domain.WarehouseType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/*
 * 창고 등록 요청 본문(JSON).
 * 컨트롤러에서 @Valid를 붙이면 아래 어노테이션 규칙을 검사하고,
 * 위반하면 MethodArgumentNotValidException -> 400 INVALID_INPUT_VALUE.
 */
public record WarehouseCreateRequest(
        @NotBlank String code,              // null, "", "   " 모두 거부
        @NotBlank String name,
        @NotNull WarehouseType type,        // enum은 공백 개념이 없으므로 @NotNull
        @NotBlank String address,
        String supplyWarehouseCode          // 본사면 없음, 지점이면 필수 -> 유형에 따라 달라서 서비스에서 검사
) {
}
