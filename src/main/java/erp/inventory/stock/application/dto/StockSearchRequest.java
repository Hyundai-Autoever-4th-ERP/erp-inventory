package erp.inventory.stock.application.dto;

import erp.inventory.stock.domain.StockStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;

import java.util.List;

/*
 * S1. 재고 목록 검색 조건 (쿼리 파라미터).
 * 예: GET /api/inventory/stocks?keyword=패드&warehouseCodes=WH-HQ-001,WH-HQ-002&status=WARN&sort=CURRENT_STOCK&direction=DESC
 * 모든 값은 선택. 보내지 않으면 그 조건은 적용하지 않는다.
 */
public record StockSearchRequest(
        @Schema(description = "통합 검색: 부품명 또는 부품 코드 부분 일치 (대소문자 무시, 최대 50자)", example = "패드")
        @Size(max = 50)
        String keyword,
        @Schema(description = "창고 코드 여러 개 (쉼표로 구분하거나 파라미터를 반복). 없으면 전체. 지점 사용자는 자기 창고만 가능",
                example = "WH-HQ-001,WH-HQ-002")
        List<String> warehouseCodes,
        @Schema(description = "재고 상태 (GONE: 재고 없음, WARN: 안전재고 미만, OK: 정상, OVER: 안전재고의 3배 초과)")
        StockStatus status,  // 없는 값(예: XX)이면 400
        @Schema(description = "정렬 기준 (기본 ITEM_NAME)")
        StockSort sort,
        @Schema(description = "정렬 방향 (ASC, DESC. 기본 ASC)")
        Sort.Direction direction,
        @Schema(description = "페이지 번호 (0부터). page * size는 2147483647 이하", example = "0")
        @Min(0)
        Integer page,
        @Schema(description = "페이지 크기 (1~100)", example = "20")
        @Min(1) @Max(100)
        Integer size
) {

    // compact constructor: 값이 필드에 저장되기 전에 정리한다. (검증은 이 다음에 실행된다)
    public StockSearchRequest {
        keyword = blankToNull(keyword);              // "?keyword=" 처럼 빈 값은 "조건 없음"으로
        warehouseCodes = (warehouseCodes == null) ? List.of() : warehouseCodes.stream()
                .map(String::strip)
                .filter(code -> !code.isEmpty())     // "?warehouseCodes=A,,B"의 빈 칸은 무시
                .distinct()
                .toList();
        sort = (sort == null) ? StockSort.ITEM_NAME : sort;            // 기본: 부품명 오름차순
        direction = (direction == null) ? Sort.Direction.ASC : direction;
        page = (page == null) ? 0 : page;
        size = (size == null) ? 20 : size;
    }

    // 건너뛸 행 수(offset = page * size)는 int 최댓값 이하여야 한다. (페이지를 int로 계산하므로)
    // (long)으로 곱한다: int끼리 곱하면 넘친 값이 음수 등으로 바뀌어 검사를 통과할 수 있다.
    @AssertTrue
    public boolean isOffsetInRange() {
        return (long) page * size <= Integer.MAX_VALUE;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
