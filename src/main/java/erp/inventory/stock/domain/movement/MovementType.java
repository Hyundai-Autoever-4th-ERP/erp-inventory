package erp.inventory.stock.domain.movement;

/*
 * 재고 이동 사유.
 * DB에는 이름 문자열('INBOUND')로 저장한다. (@Enumerated(EnumType.STRING))
 */
public enum MovementType {
    INBOUND,    // 입고 (+): 구매 물품이 본사 창고에 들어옴(I1), 판매 주문 물품이 지점 창고에 도착함(I6)
    OUTBOUND,   // 출고 (-)
    ADJUST,     // 조정 (+/-): 실재고와 불일치 보정, 초기 재고 등록
    TRANSFER    // 이동 (+/-): 창고 간 이동 (보내는 창고 -, 받는 창고 +)
}
