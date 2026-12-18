package erp.inventory.stock.application.dto.movement;

import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.movement.MovementType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/*
 * M1. 재고 이동 이력 검색 조건 (쿼리 파라미터). 재고 이력 화면(IV-03)의 검색, 필터 바와 정렬, 페이지
 * 예: GET /api/inventory/movements?keyword=패드&movementTypes=ADJUST&from=2026-12-10&to=2026-12-16&sort=QUANTITY&direction=ASC
 * 기간 외의 조건은 선택 (보내지 않으면 그 조건은 적용하지 않는다).
 * 기간은 항상 적용한다: 보내지 않으면 최근 30일 (화면 안내서: 시작일 기본값 30일 전, 종료일 기본값 오늘)
 */
public record MovementSearchRequest(
        @Schema(description = "통합 검색어: 부품 코드 또는 부품명 부분 일치 (대소문자 무시, 100자 이내)", example = "패드")
        @Size(max = 100)
        String keyword,

        @Schema(description = "창고 코드 여러 개 (쉼표로 구분하거나 파라미터를 반복). 없으면 전체. 지점 사용자는 자기 창고만 가능",
                example = "WH-HQ-001,WH-HQ-002")
        List<String> warehouseCodes,

        @Schema(description = "부품 코드 (정확히 일치. 재고 조회 상세 패널의 '전체 이력 보기'로 들어올 때)", example = "ENG-OIL-0W20-4L")
        String sku,

        @Schema(description = "이동 유형 여러 개 (쉼표로 구분하거나 파라미터를 반복. INBOUND: 입고, OUTBOUND: 출고, ADJUST: 조정, TRANSFER: 창고 간 이동). 없으면 전체",
                example = "INBOUND,OUTBOUND")
        List<MovementType> movementTypes,  // 없는 값(예: XX)이 하나라도 있으면 400

        @Schema(description = "처리 번호 (정확히 일치. 예: 판매 주문 번호)", example = "SO-CURL-0001")
        String referenceNo,

        @Schema(description = "시작일 (한국 날짜, 포함). 없으면 종료일의 30일 전", example = "2026-11-16")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)  // "2026-06-15" 형식으로 받는다
        LocalDate from,

        @Schema(description = "종료일 (한국 날짜, 포함). 없으면 오늘", example = "2026-12-16")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        LocalDate to,

        @Schema(description = "정렬 기준 (CREATED_AT: 일시, SKU: 부품 코드, WAREHOUSE: 창고 코드, MOVEMENT_TYPE: 유형, "
                + "QUANTITY: 수량, PERFORMED_BY: 담당자 사번). 없으면 CREATED_AT. 같은 값이면 최신순", example = "CREATED_AT")
        MovementSort sort,  // 없는 값이면 400

        @Schema(description = "정렬 방향 (ASC, DESC). 없으면 DESC", example = "DESC")
        Sort.Direction direction,

        @Schema(description = "페이지 번호 (0부터). page * size는 2147483647 이하", example = "0")
        @Min(0)
        Integer page,

        @Schema(description = "페이지 크기 (1~100). 없으면 50 (화면 드롭다운 20, 50, 100)", example = "50")
        @Min(1) @Max(100)
        Integer size
) {

    private static final int DEFAULT_PERIOD_DAYS = 30;
    private static final int DEFAULT_SIZE = 50;
    private static final int MAX_PERIOD_DAYS = 365;
    // 받을 수 있는 날짜 범위 (4자리 연도). 범위 밖의 날짜는 시각 계산이나 DB 저장 범위를 넘을 수 있다.
    private static final LocalDate MIN_DATE = LocalDate.of(1, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);

    // compact constructor: 값이 필드에 저장되기 전에 정리한다. (검증은 이 다음에 실행된다)
    public MovementSearchRequest {
        // 목록 정리. null 요소는 지우지 않고 남겨서 아래 검증(isListElementsPresent)에서 400으로 만든다.
        // (warehouseCodes[1]=A처럼 앞 번호가 빠지면 Spring이 빈 자리를 null로 채운다. null에 strip()을 부르면 NPE -> 500)
        warehouseCodes = (warehouseCodes == null) ? List.of() : warehouseCodes.stream()
                .map(code -> (code == null) ? null : code.strip())
                .filter(code -> code == null || !code.isEmpty())     // "?warehouseCodes=A,,B"의 빈 칸은 무시
                .distinct()
                .toList();  // Stream.toList()는 null 요소를 허용한다 (List.copyOf와 다르게)
        movementTypes = (movementTypes == null) ? List.of() : movementTypes.stream()
                .distinct()
                .toList();
        keyword = blankToNull(keyword);                  // "?keyword=" 처럼 빈 값은 "조건 없음"으로
        sku = blankToNull(sku);
        referenceNo = blankToNull(referenceNo);
        to = (to == null) ? LocalDate.now(TimeZones.KST) : to;  // 기본: 오늘 (한국 날짜)
        if (from == null) {
            // 기본: 종료일 30일 전. 단, 종료일이 받을 수 있는 범위보다 이전이면 계산하지 않는다.
            // (-999999999년 같은 날짜에서 30일을 빼면 예외가 나서 500이 된다. 이런 종료일은 아래 검증에서 400)
            from = to.isBefore(MIN_DATE) ? to : to.minusDays(DEFAULT_PERIOD_DAYS);
        }
        sort = (sort == null) ? MovementSort.CREATED_AT : sort;               // 기본: 일시
        direction = (direction == null) ? Sort.Direction.DESC : direction;   // 기본: 내림차순 (최신이 위)
        page = (page == null) ? 0 : page;
        size = (size == null) ? DEFAULT_SIZE : size;
    }

    // 기간: 0001-01-01 ~ 9999-12-31 안이고, 시작일 <= 종료일
    @AssertTrue
    public boolean isPeriodValid() {
        return !from.isBefore(MIN_DATE) && !to.isAfter(MAX_DATE) && !from.isAfter(to);
    }

    // 목록에 빈 자리(null)가 없어야 한다: warehouseCodes[1]=A, movementTypes[1]=INBOUND 처럼 앞 번호가 빠진 요청은 400
    @AssertTrue
    public boolean isListElementsPresent() {
        // contains(null)은 쓰지 않는다: List.of()로 만든 빈 목록은 contains(null)에서 NPE를 던진다
        return warehouseCodes.stream().noneMatch(Objects::isNull)
                && movementTypes.stream().noneMatch(Objects::isNull);
    }

    // 기간은 시작일, 종료일을 포함해 최대 365일 (화면 안내서: 최대 조회 기간 365일, 백엔드 강제)
    // 양 끝 포함 일수 = DAYS.between + 1 이므로 DAYS.between < 365
    // 예: 2025-05-01 ~ 2026-04-30 = 365일(통과), 2025-04-30 ~ 2026-04-30 = 366일(400)
    @AssertTrue
    public boolean isPeriodWithinMax() {
        return ChronoUnit.DAYS.between(from, to) < MAX_PERIOD_DAYS;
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
