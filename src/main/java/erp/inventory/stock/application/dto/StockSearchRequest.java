package erp.inventory.stock.application.dto;

import erp.inventory.stock.domain.StockStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.AssertTrue;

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

        @Schema(description = "페이지 번호 (0부터). page * size는 2147483647 이하", example = "0")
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

    // 건너뛸 행 수(offset = page * size)는 int 최댓값 이하여야 한다.
    // JPA는 offset을 int로만 받으므로, 넘으면 조회 단계에서 예외가 나서 500이 된다 -> 요청 단계에서 400으로 막는다.
    // (long)으로 곱한다: int끼리 곱하면 넘친 값이 음수 등으로 바뀌어 검사를 통과할 수 있다.
    // @AssertTrue: false를 반환하면 검증 실패. 메서드 이름이 is로 시작해야 검증 대상으로 인식된다.
    @AssertTrue
    public boolean isOffsetInRange() {
        return (long) page * size <= Integer.MAX_VALUE;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
