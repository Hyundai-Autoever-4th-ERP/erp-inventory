package erp.inventory.warehouse.application.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/*
 * 창고 수정 요청 본문(JSON). PATCH이므로 모든 필드는 선택(보내지 않으면 null -> 변경 안 함).
 * code, type은 수정할 수 없으므로 필드 자체를 두지 않는다.
 * (요청에 code를 넣어 보내도 이 record에 없는 필드라 무시된다)
 */
public record WarehouseUpdateRequest(
        // 보내지 않는 건(null) 허용(변경 안 함), 보냈다면 공백만 있는 값은 거부 -> 등록(W1)의 @NotBlank와 같은 판단
        // 정규식 "(?s).*\\P{javaWhitespace}.*" = "공백이 아닌 문자가 최소 하나 있다"
        //   (?s): .이 줄바꿈도 포함한다 -> 화면의 여러 줄 주소("서울시 중구\n2층")도 통과
        //         (없으면 .이 줄바꿈을 못 넘어서, 등록된 두 줄 주소를 그대로 보내면 400이 된다)
        //   \P{javaWhitespace}: Character.isWhitespace가 아닌 문자. @NotBlank(String.isBlank)와 같은 기준
        //         (\S는 ASCII 공백만 알아서 전각 공백(\u3000)만 있는 값을 등록과 다르게 판단한다)
        // 길이는 등록(W1)과 같은 규칙: 이름 50자, 주소 200자 이내
        @Pattern(regexp = "(?s).*\\P{javaWhitespace}.*", message = "이름은 공백일 수 없습니다.")
        @Size(max = 50)
        String name,

        @Pattern(regexp = "(?s).*\\P{javaWhitespace}.*", message = "주소는 공백일 수 없습니다.")
        @Size(max = 200)
        String address,

        // 공급 창고 코드. 규칙(활성 본사 창고) 검사는 서비스에서 한다.
        String supplyWarehouseCode,

        // true: 재활성화, false: 비활성화, null: 변경 안 함
        // boolean(기본형)은 null을 담을 수 없어서, 안 보내면 false가 되어 "비활성화"로 오해된다.
        Boolean active
) {
}
