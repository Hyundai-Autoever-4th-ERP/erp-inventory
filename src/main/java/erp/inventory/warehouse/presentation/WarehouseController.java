package erp.inventory.warehouse.presentation;

import erp.inventory.global.response.ApiResponse;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import java.util.List;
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
    @GetMapping("/{warehouseId}")
    public ApiResponse<WarehouseResponse> getWarehouse(@PathVariable Long warehouseId) { // URL의 {warehouseId} 값을 받음
        return ApiResponse.success(warehouseService.getWarehouse(warehouseId));
    }
}
