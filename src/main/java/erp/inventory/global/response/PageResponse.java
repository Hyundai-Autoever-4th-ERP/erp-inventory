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
}
