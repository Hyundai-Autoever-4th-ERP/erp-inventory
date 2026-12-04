package erp.inventory.global.exception;

import lombok.Getter;

/*
 * 비즈니스 규칙 위반을 나타내는 예외.
 * 어떤 에러인지는 ErrorCode로 구분한다.
 * RuntimeException을 상속하므로 메서드에 throws를 선언하지 않아도 된다.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());  // 로그에 메시지가 찍히도록 부모에게도 전달
        this.errorCode = errorCode;
    }
}
