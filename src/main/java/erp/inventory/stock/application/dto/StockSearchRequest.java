package erp.inventory.stock.application.dto;

import erp.inventory.stock.domain.StockStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/*
 * S1. 재고 목록 검색 조건 (쿼리 파라미터).
 * 예: GET /api/inventory/stocks?warehouseCode=WH-HQ-001&sku=oil&status=WARN&page=0&size=20
 * 모든 값은 선택. 보내지 않으면 null -> 그 조건은 적용하지 않는다.
 */
public record StockSearchRequest(
        @Schema(description = "창고 코드 (정확히 일치). 지점 사용자는 자기 창고만 가능", example = "WH-HQ-001")
        String warehouseCode,

        @Schema(description = "부품 코드 검색 (부분 일치, 대소문자 무시. %, _도 글자 그대로 검색)", example = "oil")
        String sku,

        @Schema(description = "재고 상태 (OK, WARN: 안전재고 미만, GONE: 재고 없음)")
        StockStatus status,  // 없는 값(예: XX)이면 400

        @Schema(description = "페이지 번호 (0부터)", example = "0")
        @Min(0)
        Integer page,

        @Schema(description = "페이지 크기 (1~100)", example = "20")
        @Min(1) @Max(100)
        Integer size
) {

    // compact constructor: 값이 필드에 저장되기 전에 정리한다. (검증은 이 다음에 실행된다)
    public StockSearchRequest {
        warehouseCode = blankToNull(warehouseCode);  // "?sku=" 처럼 빈 값은 "조건 없음"으로
        sku = blankToNull(sku);
        page = (page == null) ? 0 : page;             // 기본값
        size = (size == null) ? 20 : size;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
