package erp.inventory.warehouse.application.dto;

import erp.inventory.warehouse.domain.WarehouseType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/*
 * 창고 등록 요청 본문(JSON).
 * 컨트롤러에서 @Valid를 붙이면 아래 어노테이션 규칙을 검사하고,
 * 위반하면 MethodArgumentNotValidException -> 400 INVALID_INPUT_VALUE.
 * 길이, 형식은 창고 관리 화면 안내서 기준 (코드 영숫자, 이름 1~50자, 주소 200자 이내)
 */
public record WarehouseCreateRequest(
        // 영문, 숫자, 하이픈만 (기존 코드 WH-HQ-001 형식 때문에 하이픈은 허용)
        // 공백도 거부한다: 앞뒤 공백이 붙은 코드가 저장되면 "WH-HQ-001"과 "WH-HQ-001 "이 다른 창고가 된다
        @NotBlank                           // null, "", "   " 모두 거부
        @Pattern(regexp = "[A-Za-z0-9-]+", message = "창고 코드는 영문, 숫자, 하이픈(-)만 쓸 수 있습니다.")
        String code,
        @NotBlank @Size(max = 50) String name,
        @NotNull WarehouseType type,        // enum은 공백 개념이 없으므로 @NotNull
        @NotBlank @Size(max = 200) String address,
        String supplyWarehouseCode          // 본사면 없음, 지점이면 필수 -> 유형에 따라 달라서 서비스에서 검사
) {
}
