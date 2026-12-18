package erp.inventory.stock.presentation.internal;


import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.OutboundService;
import erp.inventory.stock.application.dto.outbound.OutboundRequest;
import erp.inventory.stock.application.dto.outbound.OutboundResponse;
import erp.inventory.stock.application.dto.outbound.OutboundResult;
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
 * 즉시 출고 내부 API 컨트롤러 (Sales -> Inventory 서비스 간 호출).
 * 입고(InboundController)와 같이 /internal/** 경로라 Gateway로 공개되지 않고, 사용자 토큰을 받지 않는다.
 */
@RestController
@RequestMapping("/internal/inventory")
@RequiredArgsConstructor
public class OutboundController {

    private final OutboundService outboundService;

    // I2. 즉시 출고: POST /internal/inventory/outbounds
    @Operation(summary = "즉시 출고 (내부: Sales)",
               description = """
                       예약 없이 바로 출고한다. 부품별 현재고 감소 + OUTBOUND 이력 기록 (전부 출고 또는 전부 실패).
                       가용 재고(현재고 - 예약)를 넘게 출고할 수 없다.
                       이미 처리한 referenceNo로 다시 요청하면 재고를 바꾸지 않는다.
                       - 창고와 품목별 수량이 모두 같으면: 200과 처음 결과 (타임아웃 재시도 안전)
                       - 창고, 품목, 수량 중 하나라도 다르면: 409 REFERENCE_NO_CONFLICT (내용을 바꿔 출고하려면 새 referenceNo 사용)
                       """)
    @SecurityRequirements   // 전역 bearerAuth(자물쇠) 적용에서 제외 -> 사용자 토큰 없이 호출하는 API임을 표시
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "출고 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "이미 처리된 referenceNo이고 창고, 품목별 수량이 모두 같음 "
                    + "(재고 변경 없음, 처음 결과 반환)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류, 같은 sku 중복(INVALID_INPUT_VALUE) 또는 "
                    + "출고 창고가 활성 본사 창고가 아님(INVALID_OUTBOUND_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "가용 재고 부족(INSUFFICIENT_STOCK) 또는 "
                    + "이미 처리된 referenceNo인데 창고, 품목, 수량 중 하나라도 다름(REFERENCE_NO_CONFLICT). 어느 경우든 아무것도 출고되지 않음", content = @Content)
    })
    @PostMapping("/outbounds")
    public ResponseEntity<ApiResponse<OutboundResponse>> ship(@Valid @RequestBody OutboundRequest request) {
        OutboundResult result = outboundService.ship(request);

        // 처음 출고면 201, 이미 처리된 요청이면 200 (입고와 같은 이유로 ResponseEntity 사용)
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.success(result.response()));
    }
}
