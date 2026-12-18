package erp.inventory.stock.domain.reservation;


/*
 * 예약 상태. RESERVED에서만 CONFIRMED 또는 CANCELED로 바뀔 수 있다 (한 방향, 되돌리기 없음).
 */
public enum ReservationStatus {
    RESERVED,       // 예약 중: 재고의 reserved_stock에 잡혀 있다
    CONFIRMED,      // 확정: 현재고와 예약 재고에서 빠지고 OUTBOUND 이력이 남았다
    CANCELED        // 해제: 예약 재고에서만 빠졌다 (현재고 변화 없음)
}
