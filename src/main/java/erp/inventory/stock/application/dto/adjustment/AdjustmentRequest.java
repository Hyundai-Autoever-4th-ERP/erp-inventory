package erp.inventory.stock.application.dto.adjustment;

import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import erp.inventory.stock.domain.adjustment.AdjustmentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/*
 * A1. 재고 직접 추가, 조정 요청 본문 (조정 화면 IV-02의 입력 필드).
 * quantity의 뜻은 type에 따라 다르다: 증가/감소는 바꿀 양, 실사 보정은 실측 최종 수량.
 * expectedCurrentStock: 화면에 표시된 "현재 재고". 서버의 현재고와 다르면 그 사이에 다른 사용자가 바꾼 것 -> 409
 *   (실사 보정은 최종 수량을 덮어쓰므로, 화면을 본 뒤 들어온 입출고를 모르고 덮어쓰지 않도록 반드시 확인한다)
 */
public record AdjustmentRequest(
        @Schema(description = "요청 키 (멱등 키). 저장 버튼을 처음 누를 때 화면이 만든 값(UUID 권장)을 재시도에도 그대로 보낸다. "
                + "같은 키의 조정은 한 번만 반영되고, 재요청에는 처음 결과를 200으로 돌려준다", example = "7f9c2b1e-4d3a-4f0e-9a51-2c8e6b0d1f37")
        @NotBlank
        @Size(max = 100)
        String idempotencyKey,

        @Schema(description = "창고 코드 (활성 창고)", example = "WH-HQ-001")
        @NotBlank
        String warehouseCode,

        @Schema(description = "부품 코드 (Item에 등록된 활성 부품)", example = "ENG-OIL-0W20-4L")
        @NotBlank
        String sku,

        @Schema(description = "조정 유형 (INCREASE: 증가, DECREASE: 감소, STOCKTAKE: 실사 보정)")
        @NotNull
        AdjustmentType type,  // 없는 값(예: XX)이면 400

        @Schema(description = "수량. 증가/감소는 1 이상(바꿀 양), 실사 보정은 0 이상(실측 최종 수량). 최대 1000000", example = "2")
        @NotNull
        @Min(0) @Max(1_000_000)
        Integer quantity,

        @Schema(description = "화면에 표시된 현재 재고 (없던 조합이면 0). 서버 값과 다르면 409", example = "10")
        @NotNull
        @Min(0)
        Integer expectedCurrentStock,

        @Schema(description = "사유 (MISSING_INBOUND: 입고 누락, DAMAGED: 파손, STOCKTAKE: 실사 보정, RETURN: 반품, OTHER: 기타)")
        @NotNull
        AdjustmentReason reason,

        @Schema(description = "메모 (500자 이내). 사유가 OTHER(기타)이면 필수", example = "창고 정리 중 발견")
        @Size(max = 500)
        String memo
) {

    // compact constructor: 요청 키, 메모만 앞뒤 공백 정리, 빈 메모는 null (검증은 이 다음에 실행된다)
    // 창고 코드, 품번은 공백을 지우지 않고 받은 그대로 찾는다 (안전재고 설정 S4와 같은 규칙):
    // 창고 등록, 입고는 끝 공백까지 그대로 저장하므로, 지우고 찾으면 공백만 다른 다른 행(PART와 PART )을 조정한다.
    // (" "만 보내면 @NotBlank에서 400. 화면은 재고 목록 응답의 값을 그대로 보낸다)
    public AdjustmentRequest {
        idempotencyKey = (idempotencyKey == null) ? null : idempotencyKey.strip();
        memo = (memo == null || memo.isBlank()) ? null : memo.strip();
    }

    // 증가, 감소는 1 이상 (0은 의미 없음). 실사 보정은 0 허용 (재고 소진)
    @AssertTrue
    @Schema(hidden = true)  // 검증 메서드가 Swagger 스키마에 필드처럼 나오지 않게
    public boolean isQuantityValidForType() {
        if (type == null || quantity == null) {
            return true;  // 값 없음은 @NotNull이 따로 잡는다
        }
        return type == AdjustmentType.STOCKTAKE || quantity >= 1;
    }

    // 사유가 기타(OTHER)면 메모 필수 (화면: 사유 = "기타" -> 메모 필수 전환)
    @AssertTrue
    @Schema(hidden = true)
    public boolean isMemoPresentForOther() {
        return reason != AdjustmentReason.OTHER || memo != null;
    }
}
