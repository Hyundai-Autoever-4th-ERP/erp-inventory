package erp.inventory.stock.domain.reservation;


import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/*
 * 재고 예약. 판매 주문 승인 시 재고를 잡아 두고(I3), 지점 수령 시 확정(I4)하거나 취소 시 해제(I5)한다.
 * 행 생성은 레포지토리의 insertIfAbsent(INSERT ... ON CONFLICT DO NOTHING)가 담당한다 (예약 번호 선점).
 */
@Entity
@Table(name = "reservations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 예약 번호 (예: 판매 주문 번호). 확정 시 OUTBOUND 이력의 reference_no로도 쓴다.
    @Column(name = "reference_no", nullable = false)
    private String referenceNo;

    // 예약한 재고가 있는 창고 (활성 본사 창고)
    @Column(name = "warehouse_code", nullable = false)
    private String warehouseCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReservationStatus status;

    // 예약한 직원 사번
    @Column(name = "reserved_by", nullable = false)
    private String reservedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // 마지막 상태 변경 시각 (확정/해제)
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // 부품별 예약 수량. @ElementCollection: 별도 테이블(reservation_items)에 저장되는 값 목록
    @ElementCollection
    @CollectionTable(name = "reservation_items", joinColumns = @JoinColumn(name = "reservation_id"))
    @OrderBy("sku")
    private List<ReservationItem> items = new ArrayList<>();

    // 예약 항목 추가 (예약 직후, 재고를 잡은 부품만 추가한다)
    public void addItem(String sku, int quantity) {
        items.add(new ReservationItem(sku, quantity));
    }

    // sku별 예약 수량 (sku 오름차순: 재고 행을 잠그는 순서와 같다)
    public Map<String, Integer> quantityBySku() {
        Map<String, Integer> quantityBySku = new TreeMap<>();
        for (ReservationItem item : items) {
            quantityBySku.put(item.getSku(), item.getQuantity());
        }
        return quantityBySku;
    }

    // 같은 예약 번호의 재요청이 처음 요청과 내용(창고, sku별 수량)이 같은가
    public boolean hasSameContent(String warehouseCode, Map<String, Integer> quantityBySku) {
        return this.warehouseCode.equals(warehouseCode) && quantityBySku().equals(quantityBySku);
    }

    // 확정: RESERVED -> CONFIRMED (상태 검사는 서비스가 먼저하고, 엔티티는 잘못된 전이를 한 번 더 막는다)
    public void confirm() {
        changeStatus(ReservationStatus.CONFIRMED);
    }

    // 해제: RESERVED -> CANCELED
    public void cancel() {
        changeStatus(ReservationStatus.CANCELED);
    }

    private void changeStatus(ReservationStatus next) {
        if (status != ReservationStatus.RESERVED) {
            throw new IllegalStateException("예약 중인 예약만 바꿀 수 있습니다: " + status + " -> " + next);
        }
        this.status = next;
        this.updatedAt = Instant.now();
    }
}
