package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.MovementService;
import erp.inventory.stock.application.dto.MovementResponse;
import erp.inventory.stock.application.dto.MovementSearchRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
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

    // M1. 재고 이동 이력: GET /api/inventory/movements
    @Operation(summary = "재고 이동 이력 조회",
            description = """
                    입고, 출고, 조정, 이동 이력을 기간, 창고(여러 개), 부품, 사유, 처리 번호로 조회한다.
                    - 기간은 한국 날짜, 종료일 포함. 보내지 않으면 최근 6개월
                    - 부품 코드, 처리 번호는 정확히 일치
                    - HQ는 전체, 지점 사용자는 자기 창고만 (다른 창고 요청 시 403)
                    - 정렬: 최신순 (같은 시각이면 나중에 저장된 이력이 먼저)
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검색 조건 오류: "
                    + "시작일 > 종료일, 날짜 형식 오류, 0001-01-01 ~ 9999-12-31 밖의 날짜, 없는 movementType, "
                    + "page < 0, size 범위 밖, page * size > 2147483647(INVALID_INPUT_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "지점 사용자가 다른 창고를 요청(FORBIDDEN)", content = @Content)
    })
    @GetMapping
    public ApiResponse<PageResponse<MovementResponse>> getMovements(
            @LoginUser AuthUser loginUser,          // 1. 로그인 확인 (역할 제한 없음)
            @ParameterObject @Valid @ModelAttribute MovementSearchRequest request) {
        // 2. 쿼리 파라미터 -> record + 검증
        return ApiResponse.success(movementService.getMovements(loginUser, request));
    }
}
