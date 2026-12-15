package erp.inventory.global.response;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;

/*
 * 목록의 한 페이지. (Procurement, Item과 같은 형식)
 * 예: 재고가 45건이고 ?page=0&size=20으로 요청하면
 *     content: 1~20번째 재고, totalElements: 45, totalPages: 3
 */
public record PageResponse<T>(
        @Schema(description = "현재 페이지의 항목 목록")
        List<T> content,
        @Schema(description = "현재 페이지 번호 (0부터 시작)", example = "0")
        int page,
        @Schema(description = "한 페이지 크기", example = "20")
        int size,
        @Schema(description = "전체 항목 수", example = "45")
        long totalElements,
        @Schema(description = "전체 페이지 수", example = "3")
        int totalPages
) {

    // Spring Data의 Page -> 응답 형식으로 변환
    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }

    // 메모리에 있는 전체 목록 -> 한 페이지 (정렬을 DB가 아니라 메모리에서 하는 경우. 예: 재고 목록 S1)
    // 범위를 넘는 페이지는 빈 목록 (전체 개수와 페이지 수는 그대로 알려준다)
    public static <T> PageResponse<T> of(List<T> all, int page, int size) {
        long from = (long) page * size;  // long: int끼리 곱하면 넘칠 수 있다
        List<T> content = (from >= all.size())
                ? List.of()
                : List.copyOf(all.subList((int) from, (int) Math.min(from + size, all.size())));
        int totalPages = (all.size() + size - 1) / size;  // 올림 나눗셈 (예: 45건, 20개씩 -> 3페이지)
        return new PageResponse<>(content, page, size, all.size(), totalPages);
    }
}
