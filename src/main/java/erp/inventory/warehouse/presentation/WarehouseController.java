package erp.inventory.warehouse.presentation;

import erp.inventory.global.response.ApiResponse;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 창고 API 컨트롤러.
 */
@RestController                                 // 반환값을 JSON으로 변환해 응답 본문에 담는다.
@RequestMapping("/api/inventory/warehouses")    // 이 클래스의 모든 API 공통 경로
@RequiredArgsConstructor                        // 생성자 주입
public class WarehouseController {

    private final WarehouseService warehouseService;

    // W2. 창고 목록 조회: GET /api/inventory/warehouses
    @GetMapping
    public ApiResponse<List<WarehouseResponse>> getWarehouses() {
        return ApiResponse.success(warehouseService.getWarehouses());
    }

    // W3. 창고 상세 조회: GET /api/inventory/warehouses/{warehouseId}
    @Operation(summary = "창고 상세 조회")
    @ApiResponses({
            // @io.swagger...ApiResponse처럼 길게 쓴 이유:
            // 래퍼 ApiResponse와 이름이 같아서, Swagger쪽은 패키지 이름까지 붙여 구분한 것.
            // Swagger쪽을 import하면 반환 타입의 ApiResponse가 꼬인다.
            //
            // 200에 content를 안 쓴 이유:
            // springdoc이 반환 타입(ApiResponse<WarehouseResponse>)에서 스키마를 자동으로 채워준다.
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "400",
                    description = "숫자가 아닌 창고 ID",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = """
                                    {"success": false, "data": null,
                                    "error": {"code": "INVALID_TYPE_VALUE",
                                    "message": "요청 값의 형식이 올바르지 않습니다."}}
                                    """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "존재하지 않는 창고",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = """
                                    {"success": false, "data": null,
                                    "error": {"code": "WAREHOUSE_NOT_FOUND",
                                    "message": "창고를 찾을 수 없습니다."}}
                                    """)))
    })
    @GetMapping("/{warehouseId}")
    public ApiResponse<WarehouseResponse> getWarehouse(@PathVariable Long warehouseId) { // URL의 {warehouseId} 값을 받음
        return ApiResponse.success(warehouseService.getWarehouse(warehouseId));
    }
}
