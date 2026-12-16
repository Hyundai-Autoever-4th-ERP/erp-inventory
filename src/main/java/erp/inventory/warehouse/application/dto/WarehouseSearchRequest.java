package erp.inventory.warehouse.application.dto;

import erp.inventory.warehouse.domain.WarehouseType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;

/*
 * W2. 창고 목록 검색 조건 (쿼리 파라미터). 창고 관리 화면의 통합 검색, 유형, 상태 필터와 컬럼 정렬.
 * 예: GET /api/inventory/warehouses?keyword=서울&type=BRANCH&active=true&sort=NAME&direction=DESC
 * 모든 값은 선택. 보내지 않으면 그 조건은 적용하지 않는다 -> 아무것도 안 보내면 지금처럼 전체 목록
 * (다른 화면의 창고 드롭다운, 배포 확인도 이 API를 쓰므로 기존 호출은 그대로 동작해야 한다.
 *  화면의 상태 기본값 "활성"은 프론트가 active=true를 보내서 맞춘다)
 */
public record WarehouseSearchRequest(
        @Schema(description = "통합 검색: 창고명 또는 창고 코드 부분 일치 (대소문자 무시, 최대 50자)", example = "서울")
        @Size(max = 50)
        String keyword,

        @Schema(description = "창고 유형 (HQ: 본사, BRANCH: 지점. 화면의 DEALER). 없으면 전체")
        WarehouseType type,  // 없는 값(예: DEALER)이면 400

        @Schema(description = "활성 여부 (true: 활성, false: 비활성). 없으면 전체")
        Boolean active,      // true/false가 아니면 400

        @Schema(description = "정렬 기준 (기본 CODE)")
        WarehouseSort sort,

        @Schema(description = "정렬 방향 (ASC, DESC. 기본 ASC)")
        Sort.Direction direction
) {

    // compact constructor: 값이 필드에 저장되기 전에 정리한다. (검증은 이 다음에 실행된다)
    public WarehouseSearchRequest {
        keyword = (keyword == null || keyword.isBlank()) ? null : keyword.strip();  // "?keyword="는 조건 없음
        sort = (sort == null) ? WarehouseSort.CODE : sort;
        direction = (direction == null) ? Sort.Direction.ASC : direction;
    }

    // 조건 없는 전체 목록 (서비스 테스트 등에서 사용)
    public static WarehouseSearchRequest all() {
        return new WarehouseSearchRequest(null, null, null, null, null);
    }
}
