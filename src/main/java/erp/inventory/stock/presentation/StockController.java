package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.StockService;
import erp.inventory.stock.application.dto.stock.StockResponse;
import erp.inventory.stock.application.dto.stock.StockSearchRequest;
import erp.inventory.stock.application.dto.stock.StockSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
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

    // 검색 조건 record를 생성자로만 만든다 (M1 MovementController와 같은 설정)
    // 기본 방식은 객체를 만든 뒤 warehouseCodes[0]=A를 목록에 set()으로 넣는다.
    // 그런데 record의 목록은 바꿀 수 없는 목록(toList())이라 set()에서 예외 -> 500 (리뷰에서 재현)
    // 생성자 방식은 번호 붙은 값도 먼저 목록으로 모은 뒤 생성자에 넘긴다
    @InitBinder
    void initBinder(WebDataBinder binder) {
        binder.setDeclarativeBinding(true);
    }

    // S1. 전사 재고 목록: GET /api/inventory/stocks
    @Operation(summary = "재고 목록 조회",
            description = """
                       재고 조회 화면의 테이블. 통합 검색(부품명, 부품 코드), 창고(여러 개), 상태로 필터링하고 정렬한다.
                       HQ는 전체, 지점 사용자는 자기 창고만 조회한다.
                       - 부품명은 Item 서비스에서 가져온다 (Item에 없는 sku면 itemName null)
                       - 정렬 기본값: 부품명 오름차순. 같은 값이면 부품 코드, 창고 코드 순
                       - 최근 조정일: 조정(ADJUST) 이력의 가장 최근 시각 (초기 재고 등록 제외, 없으면 null)
                       """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검색 조건 오류: keyword 50자 초과, page < 0, size 범위 밖, page * size > 2147483647, "
                    + "없는 status, sort, direction, 목록의 빈 자리(warehouseCodes[1]만 전송 등), 잘못된 번호(warehouseCodes[abc], [256], [-1])(INVALID_INPUT_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "지점 사용자가 다른 창고를 요청(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애로 부품명을 가져올 수 없음(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @GetMapping
    public ApiResponse<PageResponse<StockResponse>> getStocks(
            @LoginUser AuthUser loginUser,          // 1. 로그인 확인 (역할 제한 없음)
            @ParameterObject @Valid @ModelAttribute StockSearchRequest request) {
        // 2. 쿼리 파라미터 -> record + 검증
        return ApiResponse.success(stockService.getStocks(loginUser, request));
    }

    // 재고 KPI: GET /api/inventory/stocks/summary
    @Operation(summary = "재고 KPI 조회",
            description = """
                    재고 조회 화면 상단 카드 4개. 화면에 들어올 때 목록 API와 별도로 한 번 호출한다.
                    범위: HQ(ADMIN, HQ_MANAGER, HQ_STAFF)는 전사, 지점 사용자는 자기 창고. 검색 조건은 받지 않는다.
                    - totalSkuCount: 범위 안 재고의 활성 부품 수 (Item 기준, 여러 창고에 있어도 1)
                    - lowStockCount / outOfStockCount: 상태 WARN / GONE 재고 행 수 (목록의 status 필터 결과 건수와 같다)
                    - recentAdjustmentCount: 오늘 포함 최근 7일(한국 시간) 조정(ADJUST) 이력 건수, 초기 재고 등록 제외
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애로 활성 부품을 확인할 수 없음(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @GetMapping("/summary")
    public ApiResponse<StockSummaryResponse> getSummary(@LoginUser AuthUser loginUser) {
        return ApiResponse.success(stockService.getSummary(loginUser));
    }

    // S2. 재고 단건: GET /api/inventory/stocks/{stockId}
    @Operation(summary = "재고 단건 조회",
            description = """
                    재고 id(재고 목록 응답의 id)로 창고 x 부품 재고 한 행을 조회한다. 응답 형식은 재고 목록(S1)의 한 행과 같다.
                    - HQ는 모든 창고, 지점 사용자는 자기 창고의 재고만 (다른 창고 재고는 403)
                    - itemName: Item 서비스의 부품명 (Item에 없는 부품이면 null)
                    - lastAdjustedAt: 최근 조정일 (초기 재고 등록 제외, 조정 이력이 없으면 null)
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "stockId가 숫자가 아님(INVALID_TYPE_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "지점 사용자가 다른 창고의 재고를 요청(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "없는 재고 id(STOCK_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애로 부품명을 가져올 수 없음(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @GetMapping("/{stockId}")  // /summary처럼 글자로 된 주소가 먼저 매칭된다
    public ApiResponse<StockResponse> getStock(@LoginUser AuthUser loginUser, @PathVariable Long stockId) {
        return ApiResponse.success(stockService.getStock(loginUser, stockId));
    }
}
