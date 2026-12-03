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

    WAREHOUSE_NOT_FOUND(HttpStatus.NOT_FOUND, "창고를 찾을 수 없습니다.");

    private final HttpStatus status;  // 응답 상태 코드
    private final String message;     // 응답 메시지
}
