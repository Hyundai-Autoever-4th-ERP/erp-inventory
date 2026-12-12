package erp.inventory.stock.presentation;

import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.InboundResult;
import erp.inventory.stock.application.InboundService;
import erp.inventory.stock.application.dto.InboundRequest;
import erp.inventory.stock.application.dto.InboundResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 입고 반영 내부 API 컨트롤러 (Procurement -> Inventory 서비스 간 호출).
 *
 * /internal/** 경로는 Gateway가 외부로 공개하지 않는다(Gateway는 /api/inventory/**만 전달).
 * 같은 내부 네트워크의 서비스만 호출할 수 있으므로 사용자 토큰(@LoginUser)을 받지 않는다.
 * 처리한 직원은 본문의 performedBy(사번)로 받는다.
 */
@RestController
@RequestMapping("/internal/inventory")
@RequiredArgsConstructor
public class InboundController {

    private final InboundService inboundService;

    // I1. 입고 반영: POST /internal/inventory/inbounds
    @Operation(summary = "입고 반영 (내부: Procurement)",
               description = """
                       구매주문 입고를 재고에 반영한다. 부품별 현재고 증가 + INBOUND 이력 기록 (전부 반영 또는 전부 실패).
                       이미 처리한 referenceNo로 다시 요청하면 재고를 바꾸지 않는다.
                       - 창고와 품목별 수량이 모두 같으면: 200과 처음 결과 (타임아웃 재시도 안전)
                       - 창고, 품목, 수량 중 하나라도 다르면: 409 REFERENCE_NO_CONFLICT (내용을 바꿔 입고하려면 새 referenceNo 사용)
                       """)
    @SecurityRequirements  // 비워 두면 전역 bearerAuth(자물쇠) 적용에서 제외 -> 토큰 없이 호출하는 API임을 표시
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "입고 반영 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "이미 처리된 referenceNo이고 창고, 품목별 수량이 모두 같음 "
                    + "(재고 변경 없음, 처음 결과 반환)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류, 같은 sku 중복(INVALID_INPUT_VALUE) 또는 "
                    + "입고 창고가 활성 본사 창고가 아님(INVALID_INBOUND_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "이미 처리된 referenceNo인데 창고, 품목, 수량 중 하나라도 다름"
                    + "(REFERENCE_NO_CONFLICT). 재고 변경 없음", content = @Content)
    })
    @PostMapping("/inbounds")
    public ResponseEntity<ApiResponse<InboundResponse>> receive(@Valid @RequestBody InboundRequest request) {
        InboundResult result = inboundService.receive(request);

        // 처음 반영이면 201, 이미 처리된 요청이면 200 -> 상태 코드가 실행 결과에 따라 달라지므로
        // @ResponseStatus(고정값) 대신 ResponseEntity로 직접 지정한다.
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.success(result.response()));
    }
}
