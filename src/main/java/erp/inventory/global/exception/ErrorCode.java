package erp.inventory.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/*
 * 서비스 전체에서 쓰는 에러 목록.
 * 에러마다 HTTP 상태 코드와 사용자에게 보여줄 메시지를 함께 정의한다.
 * 새 에러가 필요하면 여기에 한 줄 추가하면 된다. (예: INSUFFICIENT_STOCK)
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 공통
    INVALID_TYPE_VALUE(HttpStatus.BAD_REQUEST, "요청 값의 형식이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증 정보가 없거나 올바르지 않습니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),

    // 창고
    WAREHOUSE_NOT_FOUND(HttpStatus.NOT_FOUND, "창고를 찾을 수 없습니다.");

    private final HttpStatus status;  // 응답 상태 코드
    private final String message;     // 응답 메시지
}
