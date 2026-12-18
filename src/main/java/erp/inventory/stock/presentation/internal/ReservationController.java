package erp.inventory.stock.presentation.internal;

import erp.inventory.global.response.ApiResponse;
import erp.inventory.stock.application.ReservationService;
import erp.inventory.stock.application.dto.reservation.ReservationConfirmRequest;
import erp.inventory.stock.application.dto.reservation.ReservationRequest;
import erp.inventory.stock.application.dto.reservation.ReservationResponse;
import erp.inventory.stock.application.dto.reservation.ReservationResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/*
 * 재고 예약 내부 API 컨트롤러 (Sales -> Inventory 서비스 간 호출).
 * 입고/출고와 같이 /internal/** 경로라 Gateway로 공개되지 않고, 사용자 토큰을 받지 않는다.
 */
@RestController
@RequestMapping("/internal/inventory/reservations")
@RequiredArgsConstructor
public class ReservationController {

    private final ReservationService reservationService;

    // I3. 재고 예약: POST /internal/inventory/reservations
    @Operation(summary = "재고 예약 (내부: Sales)",
               description = """
                       판매 주문 승인 시 가용 재고를 잡아 둔다. 부품별 예약 재고 증가 (전부 예약 또는 전부 실패).
                       현재고와 이동 이력은 바뀌지 않는다. 응답의 reservationId로 확정(I4)/해제(I5)한다.
                       이미 예약한 referenceNo로 다시 요청하면 재고를 바꾸지 않는다.
                       - 창고와 품목별 수량이 모두 같으면: 200과 현재 예약 상태 (타임아웃 재시도 안전)
                       - 창고, 품목, 수량 중 하나라도 다르면: 409 REFERENCE_NO_CONFLICT
                       """)
    @SecurityRequirements
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "예약 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "이미 예약된 referenceNo이고 창고, 품목별 수량이 모두 같음 "
                    + "(재고 변경 없음, 현재 예약 상태 반환)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류, 같은 sku 중복(INVALID_INPUT_VALUE) 또는 "
                    + "창고가 활성 본사 창고가 아님(INVALID_OUTBOUND_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "가용 재고 부족(INSUFFICIENT_STOCK) 또는 "
                    + "이미 예약된 referenceNo인데 내용이 다름(REFERENCE_NO_CONFLICT). 어느 경우든 아무것도 예약되지 않음", content = @Content)
    })
    @PostMapping
    public ResponseEntity<ApiResponse<ReservationResponse>> reserve(@Valid @RequestBody ReservationRequest request) {
        ReservationResult result = reservationService.reserve(request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.success(result.response()));
    }

    // I4. 예약 확정: POST /internal/inventory/reservations/{reservationId}/confirm
    @Operation(summary = "예약 확정 (내부: Sales)",
               description = """
                       예약한 수량만큼 출고를 반영한다. 현재고와 예약 재고가 함께 줄고 OUTBOUND 이력이 남는다 (가용 재고는 그대로).
                       이미 확정된 예약이면 다시 출고하지 않고 200과 현재 상태를 돌려준다 (재시도 안전).
                       창고가 비활성화돼도 비활성화 전에 잡아 둔 예약은 확정할 수 있다 (본사가 이미 내보낸 출고를 반영).
                       """)
    @SecurityRequirements
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "확정 성공 또는 이미 확정된 예약"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류(INVALID_INPUT_VALUE, INVALID_TYPE_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "예약 없음(RESERVATION_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "해제된 예약(INVALID_RESERVATION_STATUS) 또는 "
                    + "같은 번호가 즉시 출고로 이미 쓰임(REFERENCE_NO_CONFLICT)", content = @Content)
    })
    @PostMapping("/{reservationId}/confirm")
    public ApiResponse<ReservationResponse> confirm(@PathVariable Long reservationId,
                                                    @Valid @RequestBody ReservationConfirmRequest request) {
        return ApiResponse.success(reservationService.confirm(reservationId, request));
    }

    // I5. 예약 해제: POST /internal/inventory/reservations/{reservationId}/cancel
    @Operation(summary = "예약 해제 (내부: Sales)",
               description = """
                       예약한 재고를 놓는다. 예약 재고만 줄고(가용 재고 증가) 현재고와 이력은 바뀌지 않는다.
                       이미 해제된 예약이면 200과 현재 상태를 돌려준다 (재시도 안전).
                       창고가 비활성화돼도 해제할 수 있다.
                       """)
    @SecurityRequirements
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "해제 성공 또는 이미 해제된 예약"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "경로 값 형식 오류(INVALID_TYPE_VALUE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "예약 없음(RESERVATION_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "확정된 예약(INVALID_RESERVATION_STATUS)", content = @Content)
    })
    @PostMapping("/{reservationId}/cancel")
    public ApiResponse<ReservationResponse> cancel(@PathVariable Long reservationId) {
        return ApiResponse.success(reservationService.cancel(reservationId));
    }
}
