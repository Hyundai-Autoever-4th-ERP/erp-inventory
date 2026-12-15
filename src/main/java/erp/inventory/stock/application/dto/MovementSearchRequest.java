package erp.inventory.stock.application.dto;

import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.MovementType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/*
 * M1. 재고 이동 이력 검색 조건 (쿼리 파라미터).
 * 예: GET /api/inventory/movements?sku=ENG-OIL-0W20-4L&from=2026-06-15&to=2026-12-15
 * 기간 외의 조건은 선택 (보내지 않으면 그 조건은 적용하지 않는다).
 * 기간은 항상 적용한다: 보내지 않으면 최근 6개월 (요구사항: 임의 부품의 6개월 이력 즉시 조회)
 */
public record MovementSearchRequest(
        @Schema(description = "창고 코드 여러 개 (쉼표로 구분하거나 파라미터를 반복). 없으면 전체. 지점 사용자는 자기 창고만 가능",
                example = "WH-HQ-001,WH-HQ-002")
        List<String> warehouseCodes,

        @Schema(description = "부품 코드 (정확히 일치)", example = "ENG-OIL-0W20-4L")
        String sku,

        @Schema(description = "이동 사유 (INBOUND: 입고, OUTBOUND: 출고, ADJUST: 조정, TRANSFER: 창고 간 이동)")
        MovementType movementType,  // 없는 값(예: XX)이면 400

        @Schema(description = "처리 번호 (정확히 일치. 예: 판매 주문 번호)", example = "SO-CURL-0001")
        String referenceNo,

        @Schema(description = "시작일 (한국 날짜, 포함). 없으면 종료일의 6개월 전", example = "2026-06-15")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)  // "2026-06-15" 형식으로 받는다
        LocalDate from,

        @Schema(description = "종료일 (한국 날짜, 포함). 없으면 오늘", example = "2026-12-15")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate to,

        @Schema(description = "페이지 번호 (0부터). page * size는 2147483647 이하", example = "0")
        @Min(0)
        Integer page,

        @Schema(description = "페이지 크기 (1~100)", example = "20")
        @Min(1) @Max(100)
        Integer size
) {

    private static final int DEFAULT_PERIOD_MONTHS = 6;
    // 받을 수 있는 날짜 범위 (4자리 연도). 범위 밖의 날짜는 시각 계산이나 DB 저장 범위를 넘을 수 있다.
    private static final LocalDate MIN_DATE = LocalDate.of(1, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);

    // compact constructor: 값이 필드에 저장되기 전에 정리한다. (검증은 이 다음에 실행된다)
    public MovementSearchRequest {
        warehouseCodes = (warehouseCodes == null) ? List.of() : warehouseCodes.stream()  // S1과 같은 정리
                .map(String::strip)
                .filter(code -> !code.isEmpty())     // "?warehouseCodes=A,,B"의 빈 칸은 무시
                .distinct()
                .toList();
        sku = blankToNull(sku);
        referenceNo = blankToNull(referenceNo);
        to = (to == null) ? LocalDate.now(TimeZones.KST) : to;  // 기본: 오늘 (한국 날짜)
        if (from == null) {
            // 기본: 종료일 6개월 전. 단, 종료일이 받을 수 있는 범위보다 이전이면 계산하지 않는다.
            // (-999999999년 같은 날짜에서 6개월을 빼면 예외가 나서 500이 된다. 이런 종료일은 아래 검증에서 400)
            from = to.isBefore(MIN_DATE) ? to : to.minusMonths(DEFAULT_PERIOD_MONTHS);
        }
        page = (page == null) ? 0 : page;
        size = (size == null) ? 20 : size;
    }

    // 기간: 0001-01-01 ~ 9999-12-31 안이고, 시작일 <= 종료일
    @AssertTrue
    public boolean isPeriodValid() {
        return !from.isBefore(MIN_DATE) && !to.isAfter(MAX_DATE) && !from.isAfter(to);
    }

    // S1과 같은 규칙: 건너뛸 행 수(page * size)는 int 최댓값 이하
    @AssertTrue
    public boolean isOffsetInRange() {
        return (long) page * size <= Integer.MAX_VALUE;
    }

    // 날짜 -> 시각 범위 [시작일 00:00, 종료일 다음 날 00:00) (한국 시간)
    // 종료일을 "포함"하려면 "다음 날 0시 미만"으로 비교한다. 23:59:59.999...의 기록까지 빠짐없이 들어온다.
    public Instant fromInclusive() {
        return from.atStartOfDay(TimeZones.KST).toInstant();
    }

    public Instant toExclusive() {
        return to.plusDays(1).atStartOfDay(TimeZones.KST).toInstant();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }
}
