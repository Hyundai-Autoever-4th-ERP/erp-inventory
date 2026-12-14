package erp.inventory.stock.domain;

/*
 * 재고 상태 (화면 강조 표시, 목록 필터용). 저장하지 않고 현재고와 안전재고로 계산한다.
 * - GONE: 재고 없음 (현재고 0)
 * - WARN: 안전재고 미만
 * - OK  : 정상
 */
public enum StockStatus {
    OK,
    WARN,
    GONE;

    // 판정 순서가 중요하다: 0이면 안전재고와 상관없이 GONE
    // (StockSpecifications.statusIs의 SQL 조건과 같은 규칙이어야 한다)
    public static StockStatus of(int currentStock, int safetyStock) {
        if (currentStock == 0) {
            return GONE;
        }
        if (currentStock < safetyStock) {
            return WARN;
        }
        return OK;
    }
}
