package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.SafetyStockService;
import erp.inventory.stock.application.dto.safety.SafetyStockRequest;
import erp.inventory.stock.application.dto.safety.SafetyStockResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 안전재고 설정 API 컨트롤러.
 * 주소는 재고 목록(StockController)과 같은 /api/inventory/stocks 아래지만, 쓰기 API라서 컨트롤러를 나눈다.
 */
@RestController
@RequestMapping("/api/inventory/stocks")
@RequiredArgsConstructor
public class SafetyStockController {

    private final SafetyStockService safetyStockService;

    // S4. 안전재고 설정: PUT /api/inventory/stocks/safety-stock
    @Operation(summary = "안전재고 설정 (ADMIN, HQ_MANAGER, HQ_STAFF)",
            description = """
                    창고 x 부품 재고 행의 안전재고를 바꾼다. 응답의 status는 바꾼 안전재고로 다시 계산한 상태.
                    - 명세서 경로(/warehouses/{warehouseId}/items/{itemId}/safety-quantity) 대신 본문으로 창고, 부품을 받는다
                      (품번에 /가 들어갈 수 있어 경로 변수로 받을 수 없다. S3와 같은 이유)
                    - 이미 있는 재고 행만 설정한다 (없으면 404). 비활성 창고는 400
                    - safetyStock: 0~1000000 정수. 0은 미설정 (부족, 과잉을 판단하지 않는다)
                    - 같은 값으로 다시 보내도 200 (PUT)
                    - 재고 수량 변화가 아니므로 이동 이력은 남기지 않는다
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "설정 성공 (이전 값, 바꾼 값, 상태 포함)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검증 실패(INVALID_INPUT_VALUE: 창고, 부품 없음, 안전재고 없음, 음수, 1000000 초과, 소수 등), "
                    + "비활성 창고(INVALID_SAFETY_STOCK_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "본사 역할이 아님(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "그 창고에 그 부품의 재고 행이 없음, 없는 창고(STOCK_NOT_FOUND)", content = @Content)
    })
    @PutMapping("/safety-stock")
    public ApiResponse<SafetyStockResponse> setSafetyStock(
            // 1. 권한: 본사 역할만 (요구사항: HQ_MANAGER, HQ_STAFF는 전사 재고 관리. 지점은 조회만)
            @LoginUser(roles = {Role.ADMIN, Role.HQ_MANAGER, Role.HQ_STAFF}) AuthUser loginUser,
            @Valid @RequestBody SafetyStockRequest request) {  // 2. 본문 검증
        return ApiResponse.success(safetyStockService.setSafetyStock(loginUser, request));
    }
}
