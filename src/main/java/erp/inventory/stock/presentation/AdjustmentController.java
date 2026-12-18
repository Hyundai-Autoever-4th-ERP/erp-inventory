package erp.inventory.stock.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.AdjustmentService;
import erp.inventory.stock.application.dto.adjustment.AdjustmentRequest;
import erp.inventory.stock.application.dto.adjustment.AdjustmentResponse;
import erp.inventory.stock.application.dto.adjustment.AdjustmentResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 재고 직접 추가, 조정 API 컨트롤러.
 */
@RestController
@RequestMapping("/api/inventory/adjustments")
@RequiredArgsConstructor
public class AdjustmentController {

    private final AdjustmentService adjustmentService;

    // A1. 재고 직접 추가, 조정: POST /api/inventory/adjustments
    @Operation(summary = "재고 직접 추가, 조정 (ADMIN, HQ_MANAGER)",
            description = """
                    재고 조정 화면(IV-02). 현재고를 바꾸고 ADJUST 이력(조정 번호, 사유, 메모, 처리자)을 남긴다.
                    - type: INCREASE(더할 수량, 1 이상), DECREASE(뺄 수량, 1 이상), STOCKTAKE(실측 최종 수량, 0 이상)
                    - idempotencyKey: 저장 버튼을 처음 누를 때 화면이 만든 요청 키. 재시도에도 같은 값을 보낸다.
                      같은 키는 한 번만 반영되고, 같은 내용의 재요청은 처음 결과를 200으로 돌려준다 (재고 숫자는 지금 값)
                    - expectedCurrentStock: 화면에 표시된 현재 재고. 서버 값과 다르면 409 (다른 사용자가 먼저 변경)
                    - 없던 부품, 창고 조합이면 재고 행을 새로 만든다 (현재 재고 0으로 보고 신규 추가)
                    - 조정 후 재고는 예약 수량 이상(예약 0이면 0 이상), 2,147,483,647 이하여야 한다 (아니면 400)
                    - reason이 OTHER(기타)이면 memo 필수
                    - 조정 번호(ADJ-...)는 서버가 만들어 이력의 처리 번호로 저장한다 (M1에서 referenceNo로 조회)
                    """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "조정 성공 (조정 전후 재고 포함)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "같은 요청 키의 재요청: 재고는 바꾸지 않고 처음 결과(조정 번호, 변화량)를 돌려준다"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "검증 실패(INVALID_INPUT_VALUE: 유형별 수량 범위, 최대 1000000, 소수, 사유 없음, 기타인데 메모 없음, 메모 500자 초과 등), "
                    + "조정 후 재고가 예약 미만이거나 2,147,483,647 초과(INVALID_ADJUSTED_STOCK), 실사 수량이 현재와 같음(NO_STOCK_CHANGE), "
                    + "활성 창고가 아님(INVALID_ADJUSTMENT_WAREHOUSE), 등록된 활성 부품이 아님(INVALID_ADJUSTMENT_ITEM)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "ADMIN, HQ_MANAGER가 아님(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "화면에 보였던 현재 재고와 지금 값이 다름(STOCK_CHANGED), 같은 요청 키로 다른 내용(ADJUSTMENT_KEY_CONFLICT). 재고 변경 없음", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "Item 서비스 장애(ITEM_SERVICE_UNAVAILABLE)", content = @Content)
    })
    @PostMapping
    public ResponseEntity<ApiResponse<AdjustmentResponse>> adjust(
            @LoginUser(roles = {Role.ADMIN, Role.HQ_MANAGER}) AuthUser loginUser,  // 1. 권한 검사 (화면도 이 두 역할만 버튼 노출)
            @Valid @RequestBody AdjustmentRequest request) {                        // 2. 본문 검증
        AdjustmentResult result = adjustmentService.adjust(loginUser, request);
        // 처음 반영이면 201, 같은 요청 키의 재요청이면 200 (입고 API와 같은 방식)
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.success(result.response()));
    }
}
