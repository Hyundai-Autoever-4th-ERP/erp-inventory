package erp.inventory.stock.domain.stock;

/*
 * 재고 상태 (화면 배지, 목록 필터, KPI용). 저장하지 않고 현재고와 안전재고로 계산한다.
 * - GONE: 재고 없음 (현재고 0)
 * - WARN: 부족 (안전재고 미만)
 * - OK  : 정상
 * - OVER: 과잉 (안전재고의 3배 초과)
 * 안전재고 0은 "미설정"으로 본다 -> 부족, 과잉을 판단할 기준이 없으므로 정상 (현재고 0이면 재고 없음)
 *
 * 선언 순서 = 상태 정렬 순서 (재고가 적은 쪽 -> 많은 쪽). enum은 선언 순서로 비교된다.
 */
public enum StockStatus {
    GONE,
    WARN,
    OK,
    OVER;

    // 현재고가 안전재고의 몇 배를 넘으면 과잉인가 (안내북에 기준이 없어 팀에서 정한 값)
    static final int OVER_MULTIPLIER = 3;

    // 판정 순서가 중요하다: 0이면 안전재고와 상관없이 GONE
    public static StockStatus of(int currentStock, int safetyStock) {
        if (currentStock == 0) {
            return GONE;
        }
        if (safetyStock == 0) {  // 안전재고 미설정
            return OK;
        }
        if (currentStock < safetyStock) {
            return WARN;
        }
        // long으로 곱한다: 안전재고가 아주 크면 int 곱셈이 넘쳐 음수가 될 수 있다
        if (currentStock > (long) safetyStock * OVER_MULTIPLIER) {
            return OVER;
        }
        return OK;
    }
}
