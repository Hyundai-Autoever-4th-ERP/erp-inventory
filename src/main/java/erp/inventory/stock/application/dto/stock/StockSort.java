package erp.inventory.stock.application.dto.stock;

/*
 * 재고 목록(S1) 정렬 기준. 화면의 정렬 드롭다운과 컬럼 헤더 클릭에 대응한다.
 * 같은 값끼리는 부품 코드 -> 창고 코드 순으로 고정한다 (StockService 참고).
 */
public enum StockSort {
    ITEM_NAME,          // 부품명 (기본)
    SKU,                // 부품 코드
    WAREHOUSE,          // 창고 코드
    CURRENT_STOCK,      // 현재고
    SAFETY_STOCK,       // 안전재고
    SAFETY_RATIO,       // 안전재고 대비 = 현재고 / 안전재고 (안전재고 미설정이면 맨 뒤)
    STATUS,             // 상태 (없음 -> 부족 -> 정상 -> 과잉)
    LAST_ADJUSTED_AT    // 최근 조정일 (조정 이력이 없으면 맨 뒤)
}
