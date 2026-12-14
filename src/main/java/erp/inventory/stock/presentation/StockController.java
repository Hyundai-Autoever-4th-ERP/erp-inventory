package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.StockService;
import erp.inventory.stock.application.dto.StockResponse;
import erp.inventory.stock.application.dto.StockSearchRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 재고 조회 API 컨트롤러.
 */
@RestController
@RequestMapping("/api/inventory/stocks")
@RequiredArgsConstructor
public class StockController {

    private final StockService stockService;

    // S1. 전사 재고 목록: GET /api/inventory/stocks
    @Operation(summary = "재고 목록 조회",
               description = "창고, 부품 코드, 상태로 필터링한다. HQ는 전체, 지점 사용자는 자기 창고만 조회한다. "
                             + "정렬: 창고 코드, 부품 코드 오름차순")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검색 조건 오류: page < 0, size 범위 밖, page * size > 2147483647, 없는 status(INVALID_INPUT_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "지점 사용자가 다른 창고를 요청(FORBIDDEN)", content = @Content)
    })
    @GetMapping
    public ApiResponse<PageResponse<StockResponse>> getStocks(
            @LoginUser AuthUser loginUser,          // 1. 로그인 확인 (역할 제한 없음)
            @ParameterObject @Valid @ModelAttribute StockSearchRequest request) {
        // 2. 쿼리 파라미터 -> record + 검증
        return ApiResponse.success(stockService.getStocks(loginUser, request));
    }
}
