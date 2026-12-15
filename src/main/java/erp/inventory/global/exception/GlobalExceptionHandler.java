package erp.inventory.global.exception;

import erp.inventory.global.response.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/*
 * 모든 컨트롤러에서 던져진 예외를 한곳에서 잡아 에러 응답으로 바꾼다.
 */
@RestControllerAdvice // 모든 @RestController에 적용되는 에러 처리기
public class GlobalExceptionHandler {

    // BusinessException이 던져지면 이 메서드가 실행된다.
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException e) {
        return toResponse(e.getErrorCode());
    }

    // URL 값을 메서드 파라미터 타입으로 바꾸지 못할 때 (예: /warehouse/abc -> Long 변환 실패)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return toResponse(ErrorCode.INVALID_TYPE_VALUE);
    }

    // 요청 본문(JSON) 문제는 모두 400 INVALID_INPUT_VALUE로 처리
    // - MethodArgumentNotValidException: @Valid 검증 실패 (예: name이 공백)
    // - HttpMessageNotReadableException: JSON을 읽을 수 없음 (예: type에 "XX", JSON 문법 오류)
    // - MissingServletRequestParameterException: 필수 쿼리 파라미터가 없음 (예: 부품 상세에 sku 없음)
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<ApiResponse<Void>> handleInvalidInput(Exception e) {
        return toResponse(ErrorCode.INVALID_INPUT_VALUE);
    }

    // ErrorCode -> 상태 코드 + 래퍼 응답 (공통)
    private ResponseEntity<ApiResponse<Void>> toResponse(ErrorCode errorCode) {
        return ResponseEntity
                .status(errorCode.getStatus())         // 상태 코드는 그대로 404 등 (200으로 바꾸지 않는다)
                .body(ApiResponse.fail(ErrorResponse.from(errorCode)));  // 에러를 래퍼로 감쌈
    }
}
