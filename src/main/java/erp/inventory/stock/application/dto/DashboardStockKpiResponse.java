package erp.inventory.stock.application.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/*
 * 대시보드 상단 KPI 그리드의 재고 카드 4개. 범위는 항상 전사 (대시보드는 HQ 전용 화면).
 * 0건도 0으로 내려준다 (화면은 숨기지 않고 숫자 0 표시).
 */
public record DashboardStockKpiResponse(
        @Schema(description = "총 SKU: Item의 활성 부품 수. Item 서비스 장애면 null (화면은 이 카드만 \"—\")", nullable = true)
        Long totalSkuCount,           // Long(참조형): 장애일 때 null을 담기 위해

        @Schema(description = "부족 재고: 상태 WARN(안전재고 미만) 재고 행 수 = 재고 목록 status=WARN 건수")
        long lowStockCount,

        @Schema(description = "무재고: 상태 GONE(현재고 0) 재고 행 수 = 재고 목록 status=GONE 건수")
        long outOfStockCount,

        @Schema(description = "최근 7일 조정: 오늘 포함 7일(한국 시간) 조정(ADJUST) 이력 건수, 초기 재고 등록 제외")
        long recentAdjustmentCount
) {
}
