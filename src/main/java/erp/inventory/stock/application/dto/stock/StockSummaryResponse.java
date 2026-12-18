package erp.inventory.stock.application.dto.stock;

/*
 * 재고 조회 화면 상단 KPI 카드 4개. 범위: HQ는 전사, 지점은 자기 창고.
 * 0건도 0으로 내려준다 (화면은 숨기지 않고 숫자 0 표시).
 */
public record StockSummaryResponse(
        long totalSkuCount,           // 총 SKU: 범위 안 재고 행의 부품 중 활성 부품 수 (같은 부품이 여러 창고에 있어도 1)
        long lowStockCount,           // 부족 재고: 상태 WARN 재고 행 수 (= 목록 status=WARN의 totalElements)
        long outOfStockCount,         // 재고 없음: 상태 GONE 재고 행 수 (= 목록 status=GONE의 totalElements)
        long recentAdjustmentCount    // 최근 7일 조정: 오늘 포함 7일(한국 시간) 동안의 조정(ADJUST) 이력 건수
) {
}