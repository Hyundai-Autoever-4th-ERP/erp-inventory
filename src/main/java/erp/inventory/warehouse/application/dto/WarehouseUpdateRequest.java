package erp.inventory.warehouse.application.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/*
 * 창고 수정 요청 본문(JSON). PATCH이므로 모든 필드는 선택(보내지 않으면 null -> 변경 안 함).
 * code, type은 수정할 수 없으므로 필드 자체를 두지 않는다.
 * (요청에 code를 넣어 보내도 이 record에 없는 필드라 무시된다)
 */
public record WarehouseUpdateRequest(
        // 보내지 않는 건(null) 허용, 보냈다면 공백만 있는 값은 거부
        // 정규식 ".*\\S.*" = "공백이 아닌 문자(\S)가 최소 하나 있다"
        // 길이는 등록(W1)과 같은 규칙: 이름 50자, 주소 200자 이내
        @Pattern(regexp = ".*\\S.*", message = "이름은 공백일 수 없습니다.")
        @Size(max = 50)
        String name,

        @Pattern(regexp = ".*\\S.*", message = "주소는 공백일 수 없습니다.")
        @Size(max = 200)
        String address,

        // 공급 창고 코드. 규칙(활성 본사 창고) 검사는 서비스에서 한다.
        String supplyWarehouseCode,

        // true: 재활성화, false: 비활성화, null: 변경 안 함
        // boolean(기본형)은 null을 담을 수 없어서, 안 보내면 false가 되어 "비활성화"로 오해된다.
        Boolean active
) {
}
