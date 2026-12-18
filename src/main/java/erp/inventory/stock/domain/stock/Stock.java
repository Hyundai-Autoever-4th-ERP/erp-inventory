package erp.inventory.stock.domain.stock;


import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/*
 * 재고 엔티티. 창고(warehouseCode) x 부품(sku) 한 쌍당 한 행.
 * 행 생성은 레포지토리의 insertIfAbsent(INSERT ... ON CONFLICT DO NOTHING)가 담당하므로
 * 생성자/팩토리 메서드를 두지 않는다.
 */
@Entity
@Table(name = "stocks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Stock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 부품 코드 (예: ENG-OIL-5W30-1L)
    @Column(nullable = false)
    private String sku;

    // 창고 코드. 창고도 id가 아니라 code로 참조한다 (Warehouse.supplyWarehouseCode와 같은 방식)
    @Column(name = "warehouse_code", nullable = false)
    private String warehouseCode;

    // 현재고: 창고 소유 수량. 이동 중인 물건은 받는 쪽이 수령 확인할 때까지 보내는 창고에 포함
    @Column(name = "current_stock", nullable = false)
    private int currentStock;

    // 예약 재고: 승인됐지만 아직 지점이 수령 확인하지 않은 수량
    @Column(name = "reserved_stock", nullable = false)
    private int reservedStock;

    // 안전 재고: 이 수량 미만이면 부족(WARN)
    @Column(name = "safety_stock", nullable = false)
    private int safetyStock;

    // 적치 위치 (예: A-3-12). 지점 재고는 없을 수 있다.
    private String location;

    // 가용 재고 = 현재고 - 예약 재고. 저장하지 않고 계산한다.
    public int getAvailableStock() {
        return currentStock - reservedStock;
    }

    // 재고 상태 (GONE / WARN / OK). 저장하지 않고 계산한다.
    public StockStatus getStatus() {
        return StockStatus.of(currentStock, safetyStock);
    }

    // 입고: 현재고 증가.
    // 수량 검증은 요청 DTO에서 하지만, 엔티티도 스스로 잘못된 상태가 되지 않게 한 번 더 막는다.
    public void increase(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("입고 수량은 1 이상이어야 합니다: " + quantity);
        }
        this.currentStock += quantity;
    }

    // 출고: 현재고 감소.
    // 가용 재고(현재고 - 예약) 확인은 서비스가 먼저 하고(409 응답), 엔티티는 잘못된 상태가 되지 않게 한 번 더 막는다.
    // 예약된 수량은 다른 주문이 가져가기로 한 것이므로 출고할 수 었다.
    public void decrease(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("출고 수량은 1 이상이어야 합니다: " + quantity);
        }
        if (quantity > getAvailableStock()) {
            throw new IllegalStateException("가용 재고보다 많이 출고 할 수 없습니다: " + quantity);
        }
        this.currentStock -= quantity;
    }

    // 재고 조정 (A1): 현재고를 +/- 변화량만큼 바꾼다 (실사 결과 차이, 파손 등 입출고 외 보정)
    // 줄일 때는 가용 재고(현재고 - 예약)까지만: 예약된 수량은 다른 주문이 가져가기로 한 것이므로 줄일 수 없다.
    // 확인은 서비스가 먼저 하고(400 응답), 엔티티는 잘못된 상태가 되지 않게 한 번 더 막는다.
    public void adjust(int quantityChange) {
        if (quantityChange == 0) {
            throw new IllegalArgumentException("조정 수량은 0일 수 없습니다");
        }
        if (-quantityChange > getAvailableStock()) {
            throw new IllegalStateException("가용 재고보다 많이 줄일 수 없습니다: " + quantityChange);
        }
        this.currentStock = Math.addExact(this.currentStock, quantityChange);  // int 범위를 넘으면 예외 (조용히 음수가 되지 않게)
    }

    // 안전재고 설정 (S4): 현재고, 예약은 그대로. 상태(부족, 정상, 과잉)는 바뀐 값으로 다시 계산된다.
    // 범위 검증은 요청 DTO에서 하지만, 엔티티도 음수가 되지 않게 한 번 더 막는다 (DB에도 CHECK (safety_stock >= 0))
    public void changeSafetyStock(int safetyStock) {
        if (safetyStock < 0) {
            throw new IllegalArgumentException("안전재고는 0 이상이어야 합니다: " + safetyStock);
        }
        this.safetyStock = safetyStock;
    }

    // 예약: 예약 재고 증가 (현재고는 그대로). 가용 재고만큼만 예약할 수 있다.
    public void reserve(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("예약 수량은 1 이상이어야 합니다: " + quantity);
        }
        if (quantity > getAvailableStock()) {
            throw new IllegalStateException("가용 재고보다 많이 예약할 수 없습니다: " + quantity);
        }
        this.reservedStock += quantity;
    }

    // 예약 확정(출고): 예약 재고와 현재고를 함께 감소. 가용 재고(현재고 - 예약)는 그대로다.
    public void confirmReservation(int quantity) {
        requireReserved(quantity);
        this.reservedStock -= quantity;
        this.currentStock -= quantity;
    }

    // 예약 해제: 예약 재고만 감소 -> 그만큼 가용 재고가 다시 늘어난다.
    public void releaseReservation(int quantity) {
        requireReserved(quantity);
        this.reservedStock -= quantity;
    }

    private void requireReserved(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("수량은 1 이상이어야 합니다: " + quantity);
        }
        if (quantity > reservedStock) {
            throw new IllegalStateException("예약 재고보다 많이 줄일 수 없습니다: " + quantity);
        }
    }
}
