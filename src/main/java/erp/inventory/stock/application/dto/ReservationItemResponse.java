package erp.inventory.stock.application.dto;

import erp.inventory.stock.domain.ReservationItem;

/*
 * 예약 응답의 부품별 항목.
 */
public record ReservationItemResponse(
        String sku,
        int quantity
) {
    public static ReservationItemResponse from(ReservationItem item) {
        return new ReservationItemResponse(item.getSku(), item.getQuantity());
    }
}
