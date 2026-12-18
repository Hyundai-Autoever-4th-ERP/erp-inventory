package erp.inventory.stock.domain.adjustment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/*
 * 재고 조정 처리 기록 (A1 멱등성). 요청 키(idempotencyKey)당 한 행.
 * "이 요청 키는 이미 처리(또는 처리 중)"라는 표시로, 같은 조정이 두 번 반영되지 않게 한다. (InboundReceipt와 같은 원리)
 * 재요청이 처음 요청과 같은 내용인지 비교하려고 요청 내용을 함께 저장한다.
 * 행 생성은 레포지토리의 insertIfAbsent(INSERT ... ON CONFLICT DO NOTHING)가 담당한다.
 */
@Entity
@Table(name = "adjustment_receipts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdjustmentReceipt {

    @Id
    @Column(name = "idempotency_key")
    private String idempotencyKey;

    @Column(name = "adjustment_no", nullable = false)
    private String adjustmentNo;      // 이력(stock_movements.reference_no)과 같은 조정 번호

    @Column(name = "warehouse_code", nullable = false)
    private String warehouseCode;

    @Column(nullable = false)
    private String sku;

    @Enumerated(EnumType.STRING)
    @Column(name = "adjustment_type", nullable = false)
    private AdjustmentType adjustmentType;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "expected_current_stock", nullable = false)
    private int expectedCurrentStock;  // 반영됐다면 = 조정 전 현재고

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AdjustmentReason reason;

    private String memo;

    @Column(name = "performed_by", nullable = false)
    private String performedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
