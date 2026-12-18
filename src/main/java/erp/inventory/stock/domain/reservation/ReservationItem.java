package erp.inventory.stock.domain.reservation;


import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/*
 * 예약의 부품별 항목 (reservation_items 테이블의 한 행).
 * @Embeddable: 자기 id 없이 Reservation에 딸린 값. Reservation을 통해서만 저장/조회된다.
 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReservationItem {

    @Column(nullable = false)
    private String sku;

    @Column(nullable = false)
    private int quantity;

    ReservationItem(String sku, int quantity) {
        this.sku = sku;
        this.quantity = quantity;
    }
}
