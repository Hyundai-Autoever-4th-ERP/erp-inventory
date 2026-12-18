package erp.inventory.stock.domain.adjustment;

/*
 * 재고 조정 유형 (조정 화면의 라디오 3개). 요청의 quantity가 무엇을 뜻하는지 정한다.
 */
public enum AdjustmentType {
    INCREASE,   // 증가: 더할 수량 (1 이상) -> 조정 후 = 현재 + 수량
    DECREASE,   // 감소: 뺄 수량 (1 이상)   -> 조정 후 = 현재 - 수량
    STOCKTAKE   // 실사 보정: 실측 최종 수량 (0 이상, 0 = 재고 소진) -> 조정 후 = 입력값 그대로
}
