package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.MovementService;
import erp.inventory.stock.application.dto.movement.MovementResponse;
import erp.inventory.stock.application.dto.movement.MovementSearchRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 재고 이동 이력 API 컨트롤러.
 */
@RestController
@RequestMapping("/api/inventory/movements")
@RequiredArgsConstructor
public class MovementController {

    private final MovementService movementService;

    // 검색 조건(record)은 생성자로만 값을 채운다 (declarative binding).
    // 기본값(false)이면 생성자로 만든 뒤 "warehouseCodes[0]=..." 같은 번호 붙은 파라미터를 한 번 더 넣으려고
    // record의 목록(불변 List)에 set()을 호출해 UnsupportedOperationException -> 500이 된다.
    // true로 두면 생성자 바인딩만 하므로 번호 붙은 파라미터도 생성자에서 목록으로 받고, 빈 자리(null)는 검증에서 400이 된다.
    @InitBinder
    void initBinder(WebDataBinder binder) {
        binder.setDeclarativeBinding(true);
    }

    // M1. 재고 이동 이력: GET /api/inventory/movements
    @Operation(summary = "재고 이동 이력 조회",
            description = """
                    재고 이력 화면(IV-03). 입고, 출고, 조정, 이동 이력을 통합 검색어, 기간, 창고(여러 개), 부품, 유형(여러 개), 처리 번호로 조회한다.
                    - keyword: 부품 코드 또는 부품명 부분 일치 (대소문자 무시)
                    - 기간은 한국 날짜, 시작일과 종료일 포함 최대 365일. 보내지 않으면 최근 30일 (종료일 30일 전 ~ 오늘)
                    - sku(부품 코드), referenceNo(처리 번호)는 정확히 일치
                    - HQ는 전체, 지점 사용자는 자기 창고만 (다른 창고 요청 시 403). 비활성 창고, 부품의 이력도 나온다
                    - 정렬: sort(일시, 부품 코드, 창고 코드, 유형, 수량, 담당자 사번) + direction. 기본은 일시 내림차순.
                      일시 정렬에서 같은 시각이면 저장 순서도 같은 방향 (오름차순이면 먼저 저장된 이력이 먼저, 내림차순이면 나중 것이 먼저)
                      다른 기준에서 같은 값이면 최신순 (같은 시각이면 나중에 저장된 이력이 먼저)
                    - 페이지 크기 기본 50, 최대 100. 범위를 넘는 페이지는 빈 목록 (totalPages로 마지막 페이지를 알 수 있다)
                    - 응답에 부품명(itemName, Item 서비스), 창고명(warehouseName) 포함
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검색 조건 오류: "
                    + "검색어 100자 초과, 시작일 > 종료일, 기간 365일 초과, 날짜 형식 오류, 0001-01-01 ~ 9999-12-31 밖의 날짜, 없는 movementTypes, 없는 sort, direction, 목록의 빈 자리(warehouseCodes[1]만 전송 등), "
                    + "page < 0, size 범위 밖, page * size > 2147483647(INVALID_INPUT_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "지점 사용자가 다른 창고를 요청(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애(ITEM_SERVICE_UNAVAILABLE). 부품명, 통합 검색에 필요", content = @Content)
    })
    @GetMapping
    public ApiResponse<PageResponse<MovementResponse>> getMovements(
            @LoginUser AuthUser loginUser,          // 1. 로그인 확인 (역할 제한 없음)
            @ParameterObject @Valid @ModelAttribute MovementSearchRequest request) {
        // 2. 쿼리 파라미터 -> record + 검증
        return ApiResponse.success(movementService.getMovements(loginUser, request));
    }
}
