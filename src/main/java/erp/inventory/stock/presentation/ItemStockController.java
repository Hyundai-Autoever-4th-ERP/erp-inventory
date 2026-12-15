package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.StockService;
import erp.inventory.stock.application.dto.ItemStockResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 부품 기준 재고 조회 API 컨트롤러. (주소가 /api/inventory/items로 시작해서 StockController와 나눈다)
 */
@RestController
@RequestMapping("/api/inventory/items")
@RequiredArgsConstructor
public class ItemStockController {

    private final StockService stockService;

    // S3. 부품 상세: GET /api/inventory/items/{sku}/stocks
    @Operation(summary = "부품 상세 조회 (창고별 재고, 최근 이동 5건)",
            description = """
                    재고 조회 화면에서 행을 클릭했을 때 우측 패널. 부품 하나의 정보, 창고별 재고, 최근 이동 5건을 한 번에 조회한다.
                    HQ(ADMIN, HQ_MANAGER, HQ_STAFF)는 모든 창고, 지점 사용자는 자기 창고만 담긴다.
                    - 조회 범위 안에 그 부품의 재고가 없으면 404 (다른 지점 부품인지 알 수 없도록 403이 아니라 404)
                    - 부품 정보(이름, 분류, 활성)는 Item 서비스. Item에 없는 sku면 itemName, category는 null, active는 false
                    - 이미지는 Item에 없어서 내려주지 않는다
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "조회 범위 안에 그 부품의 재고가 없음(STOCK_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @GetMapping("/{sku}/stocks")
    public ApiResponse<ItemStockResponse> getItemStocks(@LoginUser AuthUser loginUser,
                                                        @PathVariable String sku) {
        return ApiResponse.success(stockService.getItemStocks(loginUser, sku));
    }
}
