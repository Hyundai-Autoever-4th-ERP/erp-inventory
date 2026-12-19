package erp.inventory.warehouse.presentation.internal;

import erp.inventory.global.response.ApiResponse;
import erp.inventory.warehouse.application.WarehouseService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
@RequiredArgsConstructor
public class SupplyWarehouseController {

    private final WarehouseService warehouseService;

    @GetMapping("/internal/inventory/supply-warehouse")
    public ApiResponse<String> getSupplyWarehouse(@RequestParam String branchCode) {
        return ApiResponse.success(warehouseService.getSupplyCode(branchCode));
    }
}
