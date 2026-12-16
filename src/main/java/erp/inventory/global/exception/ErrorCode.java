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
    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    INVALID_TYPE_VALUE(HttpStatus.BAD_REQUEST, "요청 값의 형식이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증 정보가 없거나 올바르지 않습니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),

    // 창고
    WAREHOUSE_NOT_FOUND(HttpStatus.NOT_FOUND, "창고를 찾을 수 없습니다."),
    DUPLICATE_WAREHOUSE_CODE(HttpStatus.BAD_REQUEST, "이미 사용 중인 창고 코드입니다."),  // 화면 안내서: 400 + 입력 칸 아래 에러
    INVALID_SUPPLY_WAREHOUSE(HttpStatus.BAD_REQUEST, "공급 창고 지정이 올바르지 않습니다."),
    WAREHOUSE_IN_USE(HttpStatus.CONFLICT, "활성 지점 창고에 공급 중인 창고는 비활성화할 수 없습니다."),
    LAST_ACTIVE_HQ_WAREHOUSE(HttpStatus.CONFLICT, "마지막 활성 본사 창고는 비활성화할 수 없습니다."),

    // 재고
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "재고를 찾을 수 없습니다."),
    INVALID_INBOUND_WAREHOUSE(HttpStatus.BAD_REQUEST, "입고 창고는 활성 상태의 본사 창고여야 합니다."),
    INVALID_OUTBOUND_WAREHOUSE(HttpStatus.BAD_REQUEST, "출고 창고는 활성 상태의 본사 창고여야 합니다."),
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "가용 재고가 부족합니다."),
    REFERENCE_NO_CONFLICT(HttpStatus.CONFLICT, "이미 다른 내용으로 처리된 번호입니다."),

    // 재고 조정
    INVALID_ADJUSTMENT_WAREHOUSE(HttpStatus.BAD_REQUEST, "조정 창고는 활성 상태의 창고여야 합니다."),
    INVALID_ADJUSTMENT_ITEM(HttpStatus.BAD_REQUEST, "등록된 활성 부품만 조정할 수 있습니다."),
    INVALID_ADJUSTED_STOCK(HttpStatus.BAD_REQUEST, "조정 후 재고는 예약 수량 이상, 2,147,483,647 이하여야 합니다."),
    NO_STOCK_CHANGE(HttpStatus.BAD_REQUEST, "실사 수량이 현재 재고와 같아 조정할 내용이 없습니다."),
    ADJUSTMENT_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 요청 키로 다른 내용의 조정이 이미 처리되었습니다."),
    STOCK_CHANGED(HttpStatus.CONFLICT, "다른 사용자가 먼저 재고를 변경했습니다. 현재 재고를 다시 확인해 주세요."),

    // 지점 입고
    OUTBOUND_NOT_FOUND(HttpStatus.NOT_FOUND, "출고 기록을 찾을 수 없습니다."),
    INVALID_RECEIVING_WAREHOUSE(HttpStatus.BAD_REQUEST, "받는 창고는 출고 창고에서 공급받는 활성 상태의 지점 창고여야 합니다."),
    INVALID_RECEIVED_ITEMS(HttpStatus.BAD_REQUEST, "수령 품목은 출고된 품목과 같아야 하고, 수령 수량은 출고 수량 이하여야 합니다."),

    // 재고 예약
    RESERVATION_NOT_FOUND(HttpStatus.NOT_FOUND, "예약을 찾을 수 없습니다."),
    INVALID_RESERVATION_STATUS(HttpStatus.CONFLICT, "확정된 예약은 해제할 수 없고, 해제된 예약은 확정할 수 없습니다."),

    // 안전재고 설정
    INVALID_SAFETY_STOCK_WAREHOUSE(HttpStatus.BAD_REQUEST, "안전재고는 활성 상태 창고의 재고만 설정할 수 있습니다."),

    // 다른 서비스 호출
    ITEM_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "부품 서비스에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;  // 응답 상태 코드
    private final String message;     // 응답 메시지
}
