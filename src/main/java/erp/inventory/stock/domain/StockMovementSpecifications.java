package erp.inventory.stock.domain;

import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;

/*
 * 재고 이동 이력 검색 조건 (M1). 조건 하나 = WHERE 절 한 조각. 서비스에서 값이 있는 조건만 골라 AND로 합친다.
 * 부품 코드와 처리 번호는 정확히 일치로 찾는다: "이 부품의 이력", "이 주문의 이력"을 보는 용도이고,
 * sku = ? 이어야 인덱스 (sku, created_at)를 쓸 수 있다. (LIKE '%..%'는 인덱스를 못 쓴다)
 */
public final class StockMovementSpecifications {

    private StockMovementSpecifications() {
    }

    // WHERE created_at >= ? AND created_at < ?  (시작 포함, 끝 미포함)
    public static Specification<StockMovement> createdAtBetween(Instant fromInclusive, Instant toExclusive) {
        return (root, query, cb) -> cb.and(
                cb.greaterThanOrEqualTo(root.get("createdAt"), fromInclusive),
                cb.lessThan(root.get("createdAt"), toExclusive));
    }

    // WHERE warehouse_code IN (?, ?, ...)
    public static Specification<StockMovement> warehouseCodeIn(Collection<String> warehouseCodes) {
        return (root, query, cb) -> root.get("warehouseCode").in(warehouseCodes);
    }

    // WHERE sku = ?
    public static Specification<StockMovement> skuEquals(String sku) {
        return (root, query, cb) -> cb.equal(root.get("sku"), sku);
    }

    // WHERE movement_type IN (?, ?, ...)
    public static Specification<StockMovement> movementTypeIn(Collection<MovementType> movementTypes) {
        return (root, query, cb) -> root.get("movementType").in(movementTypes);
    }

    // WHERE reference_no = ?
    public static Specification<StockMovement> referenceNoEquals(String referenceNo) {
        return (root, query, cb) -> cb.equal(root.get("referenceNo"), referenceNo);
    }
}