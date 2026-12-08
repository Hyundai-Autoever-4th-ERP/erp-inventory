package erp.inventory.global.exception;

/*
 * 에러 응답 본문.
 * 예: {"code": "WAREHOUSE_NOT_FOUND", "message": "창고를 찾을 수 없습니다."}
 */
public record ErrorResponse(String code, String message) {

    public static ErrorResponse from(ErrorCode errorCode) {
        // name(): enum 상수 이름 문자열 ("WAREHOUSE_NOT_FOUND")
        return new ErrorResponse(errorCode.name(), errorCode.getMessage());
    }
}
