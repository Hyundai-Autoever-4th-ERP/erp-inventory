package erp.inventory.stock.application.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/*
 * S4. 안전재고 설정 요청 본문.
 * 예: PUT /api/inventory/stocks/safety-stock  {"warehouseCode": "WH-HQ-001", "sku": "OIL-FLT-001", "safetyStock": 30}
 * 창고, 부품을 경로가 아니라 본문으로 받는다: 품번에 /가 들어갈 수 있어서 경로 변수로는 받을 수 없다 (S3와 같은 이유)
 */
public record SafetyStockRequest(
        @Schema(description = "창고 코드", example = "WH-HQ-001")
        @NotBlank
        String warehouseCode,

        @Schema(description = "부품 코드", example = "OIL-FLT-001")
        @NotBlank
        String sku,

        @Schema(description = "안전재고 (0~1000000, 정수). 0은 미설정 (부족, 과잉을 판단하지 않는다)", example = "30")
        @NotNull
        @Min(0) @Max(1_000_000)
        Integer safetyStock  // 1.5 같은 소수는 400 (JSON 설정 accept-float-as-int: false)
) {

    // 앞뒤 공백 정리 (검증은 이 다음에 실행된다 -> " "만 보내면 빈 값이 되어 @NotBlank에서 400)
    public SafetyStockRequest {
        warehouseCode = (warehouseCode == null) ? null : warehouseCode.strip();
        sku = (sku == null) ? null : sku.strip();
    }
}
