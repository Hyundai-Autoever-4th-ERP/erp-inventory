package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.StockService;
import erp.inventory.stock.application.dto.dashboard.DashboardStockKpiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 대시보드(HQ 홈 화면) 중 Inventory 담당 부분.
 * 대시보드의 구매 PO 카드, 발주 카드, 할 일 탭은 Procurement, Sales가 각자 제공한다.
 */
@RestController
@RequestMapping("/api/inventory/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final StockService stockService;

    // 대시보드 재고 KPI: GET /api/inventory/dashboard/kpi (ADMIN, HQ_MANAGER, HQ_STAFF 전용)
    @Operation(summary = "대시보드 재고 KPI 조회",
            description = """
                    대시보드 상단 KPI 그리드의 재고 카드 4개를 한 번에 응답한다. 범위는 전사.
                    ADMIN, HQ_MANAGER, HQ_STAFF만 호출할 수 있다 (지점 사용자는 대시보드 진입 차단 -> 403).
                    - totalSkuCount: Item의 활성 부품 수. Item 서비스 장애면 null (이 카드만 "—", 나머지는 정상)
                    - lowStockCount / outOfStockCount: 상태 WARN / GONE인 품번(SKU) 수. 같은 품번이 여러 창고에서 그 상태여도 1
                      (카드를 눌러 이동하는 재고 목록은 창고별 행이라 행 수가 더 많을 수 있다)
                    - recentAdjustmentCount: 오늘 포함 최근 7일(한국 시간) 조정 이력 건수, 초기 재고 등록 제외
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "ADMIN, HQ_MANAGER, HQ_STAFF가 아님(FORBIDDEN)", content = @Content)
    })
    @GetMapping("/kpi")
    public ApiResponse<DashboardStockKpiResponse> getKpi(
            @LoginUser(roles = {Role.ADMIN, Role.HQ_MANAGER, Role.HQ_STAFF}) AuthUser loginUser) {  // 지점 사용자면 403
        return ApiResponse.success(stockService.getDashboardKpi());
    }
}
