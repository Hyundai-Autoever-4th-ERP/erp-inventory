package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.StockService;
import erp.inventory.stock.application.dto.stock.ItemStockResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/*
 * 부품 기준 재고 조회 API 컨트롤러. (주소가 /api/inventory/items로 시작해서 StockController와 나눈다)
 */
@RestController
@RequestMapping("/api/inventory/items")
@RequiredArgsConstructor
public class ItemStockController {

    private final StockService stockService;

    // S3. 부품 상세: GET /api/inventory/items/stocks?sku={sku}
    // 품번은 쿼리 파라미터로 받는다: Item 등록 규칙상 품번에 /가 들어갈 수 있는데(예: A/B),
    // 경로 변수로 받으면 /가 경로 구분자가 되어 404, %2F로 보내면 서버가 거절해서 400이 난다
    @Operation(summary = "부품 상세 조회 (창고별 재고, 최근 이동 5건)",
            description = """
                    재고 조회 화면에서 행을 클릭했을 때 우측 패널. 부품 하나의 정보, 창고별 재고, 최근 이동 5건을 한 번에 조회한다.
                    - 품번은 쿼리 파라미터 sku로 보낸다 (/가 들어간 품번도 조회 가능. 프론트는 encodeURIComponent로 인코딩)
                    - 창고별 재고와 최근 이동은 같은 시점 기준
                    HQ(ADMIN, HQ_MANAGER, HQ_STAFF)는 모든 창고, 지점 사용자는 자기 창고만 담긴다.
                    - 조회 범위 안에 그 부품의 재고가 없으면 404 (다른 지점 부품인지 알 수 없도록 403이 아니라 404)
                    - 부품 정보(이름, 분류, 활성)는 Item 서비스. Item에 없는 sku면 itemName, category는 null, active는 false
                    - 이미지는 Item에 없어서 내려주지 않는다
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "sku 파라미터 없음(INVALID_INPUT_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "조회 범위 안에 그 부품의 재고가 없음(STOCK_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @GetMapping("/stocks")
    public ApiResponse<ItemStockResponse> getItemStocks(@LoginUser AuthUser loginUser,
                                                        @RequestParam String sku) {
        return ApiResponse.success(stockService.getItemStocks(loginUser, sku));
    }
}