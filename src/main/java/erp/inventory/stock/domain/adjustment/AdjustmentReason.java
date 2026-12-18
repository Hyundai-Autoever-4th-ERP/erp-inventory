package erp.inventory.stock.domain.adjustment;

/*
 * 재고 조정 사유 (조정 화면의 사유 드롭다운). 이력(stock_movements.reason)에 코드로 저장한다.
 * 화면 안내서: 사유 카테고리는 마스터 (코드 enum 또는 동적 마스터, 개발팀 결정)
 *   -> 5개로 고정되어 있고 바뀔 일이 적어서 enum으로 둔다. 늘어나면 마스터 테이블로 옮긴다.
 */
public enum AdjustmentReason {
    MISSING_INBOUND,  // 입고 누락
    DAMAGED,          // 파손
    STOCKTAKE,        // 실사 보정
    RETURN,           // 반품
    OTHER             // 기타 (메모 필수)
}
