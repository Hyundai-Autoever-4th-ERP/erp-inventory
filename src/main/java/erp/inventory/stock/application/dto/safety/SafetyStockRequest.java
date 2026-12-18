package erp.inventory.stock.application.dto.safety;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/*
 * S4. 안전재고 설정 요청 본문.
 * 예: PUT /api/inventory/stocks/safety-stock  {"warehouseCode": "WH-HQ-001", "sku": "OIL-FLT-001", "safetyStock": 30}
 * 창고, 부품을 경로가 아니라 본문으로 받는다: 품번에 /가 들어갈 수 있어서 경로 변수로는 받을 수 없다 (S3와 같은 이유)
 * 창고 코드, 품번은 공백을 지우지 않고 받은 그대로 찾는다:
 * 창고 등록, 입고는 끝 공백까지 그대로 저장하므로, 지우고 찾으면 공백만 다른 다른 행(PART와 PART )을 바꾼다.
 * (화면은 재고 목록 응답의 값을 그대로 보내므로 정확히 일치한다)
 */
public record SafetyStockRequest(
        @Schema(description = "창고 코드 (재고 목록 응답의 값 그대로. 공백도 글자로 비교)", example = "WH-HQ-001")
        @NotBlank  // null, "", "   " 거부
        String warehouseCode,

        @Schema(description = "부품 코드 (재고 목록 응답의 값 그대로. 공백도 글자로 비교)", example = "OIL-FLT-001")
        @NotBlank
        String sku,

        @Schema(description = "안전재고 (0~1000000, 정수). 0은 미설정 (부족, 과잉을 판단하지 않는다)", example = "30")
        @NotNull
        @Min(0) @Max(1_000_000)
        Integer safetyStock  // 1.5 같은 소수는 400 (JSON 설정 accept-float-as-int: false)
) {
}
