package erp.inventory.stock.domain.movement;


import erp.inventory.stock.domain.adjustment.AdjustmentReason;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/*
 * 재고 이동 이력. "언제, 누가, 어느 창고의 어떤 부품을, 무슨 이유로, 얼마나" 바꿨는지 기록한다.
 * append-only: 한 번 저장하면 수정,삭제하지 않는다. 그래서 변경 메서드(setter 등)가 없다.
 */
@Entity
@Table(name = "stock_movements")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockMovement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String sku;

    @Column(name = "warehouse_code", nullable = false)
    private String warehouseCode;

    // 변화량: 입고는 +, 출고는 -
    @Column(name = "quantity_change", nullable = false)
    private int quantityChange;

    @Enumerated(EnumType.STRING)
    @Column(name = "movement_type", nullable = false)
    private MovementType movementType;

    // 출처 번호 (입고는 입고 처리 번호). 중복 요청 판별에도 쓴다.
    @Column(name = "reference_no", nullable = false)
    private String referenceNo;

    // 처리한 직원 사번
    @Column(name = "performed_by", nullable = false)
    private String performedBy;

    // 처리한 직원 이름 (이동 시점의 이름을 저장. 나중에 이름이 바뀌어도 이력은 그대로)
    // 이름 없이 들어온 요청과 이 컬럼이 생기기 전의 이력은 null -> 화면은 사번만 보여준다
    @Column(name = "performed_by_name")
    private String performedByName;

    // 기록 시각. Instant = 시간대와 무관한 UTC 시점 (DB: TIMESTAMPTZ)
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // 조정 사유와 메모 (재고 조정만). 입고, 출고는 처리 번호(referenceNo)가 사유를 대신하므로 null
    @Enumerated(EnumType.STRING)
    private AdjustmentReason reason;

    private String memo;

    private StockMovement(String warehouseCode, String sku, int quantityChange,
                          MovementType movementType, String referenceNo,
                          String performedBy, String performedByName) {
        this.warehouseCode = warehouseCode;
        this.sku = sku;
        this.quantityChange = quantityChange;
        this.movementType = movementType;
        this.referenceNo = referenceNo;
        this.performedBy = performedBy;
        this.performedByName = (performedByName == null || performedByName.isBlank()) ? null : performedByName.strip();
        this.createdAt = Instant.now();
    }

    // 입고 이력 생성. 입고는 항상 +수량이다.
    public static StockMovement inbound(String warehouseCode, String sku, int quantity,
                                        String referenceNo, String performedBy, String performedByName) {
        return new StockMovement(warehouseCode, sku, quantity,
                MovementType.INBOUND, referenceNo, performedBy, performedByName);
    }

    // 출고 이력: 변화량은 음수(-quantity)로 기록한다. (이력의 합계 = 현재고)
    public static StockMovement outbound(String warehouseCode, String sku, int quantity,
                                         String referenceNo, String performedBy, String performedByName) {
        return new StockMovement(warehouseCode, sku, -quantity,
                MovementType.OUTBOUND, referenceNo, performedBy, performedByName);
    }

    // 재고 조정 이력 (A1): 변화량은 +/- 그대로, 조정 번호, 사유, 메모를 함께 기록한다
    public static StockMovement adjust(String warehouseCode, String sku, int quantityChange, String adjustmentNo,
                                       String performedBy, String performedByName,
                                       AdjustmentReason reason, String memo) {
        StockMovement movement = new StockMovement(warehouseCode, sku, quantityChange,
                MovementType.ADJUST, adjustmentNo, performedBy, performedByName);
        movement.reason = reason;
        movement.memo = memo;
        return movement;
    }
}
