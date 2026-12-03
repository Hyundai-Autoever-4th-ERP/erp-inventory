package erp.inventory.global.exception;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/*
 * 모든 컨트롤러에서 던져진 예외를 한곳에서 잡아 에러 응답으로 바꾼다.
 */
@RestControllerAdvice // 모든 @RestController에 적용되는 에러 처리기
public class GlobalExceptionHandler {

    // BusinessException이 던져지면 이 메서드가 실행된다
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        return ResponseEntity
                .status(errorCode.getStatus())         // ErrorCode에 정의한 상태 코드 (404 등)
                .body(ErrorResponse.from(errorCode));  // 에러 응답 본문
    }
}
