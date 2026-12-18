package erp.inventory.stock.domain.movement;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;
import java.util.Locale;

/*
 * 재고 이동 이력 검색 조건 (M1). 조건 하나 = WHERE 절 한 조각. 서비스에서 값이 있는 조건만 골라 AND로 합친다.
 * 부품 코드(sku)와 처리 번호는 정확히 일치로 찾는다: "이 부품의 이력", "이 주문의 이력"을 보는 용도이고,
 * sku = ? 이어야 인덱스 (sku, created_at)를 쓸 수 있다. (LIKE '%..%'는 인덱스를 못 쓴다)
 * 화면의 통합 검색(부분 일치)은 keywordMatches가 따로 맡는다.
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

    // 통합 검색 (화면 IV-03): 부품 코드 부분 일치 또는 부품명이 검색어를 포함하는 부품
    // WHERE lower(sku) LIKE '%검색어%' ESCAPE '\' OR sku IN (이름이 맞는 부품들)
    //   - 부품명은 Item 서비스에만 있다 -> 서비스가 Item 목록에서 이름이 맞는 품번을 골라 nameMatchedSkus로 넘긴다
    //   - 검색어의 %, _, \는 LIKE에서 특수 문자다 -> 앞에 \를 붙여 글자 그대로 찾는다 (예: "50%"는 "50%"가 들어간 코드만)
    public static Specification<StockMovement> keywordMatches(String keyword, Collection<String> nameMatchedSkus) {
        String pattern = "%" + escapeLike(keyword.toLowerCase(Locale.ROOT)) + "%";
        return (root, query, cb) -> {
            Predicate skuContains = cb.like(cb.lower(root.get("sku")), pattern, '\\');
            if (nameMatchedSkus.isEmpty()) {
                return skuContains;  // IN ()은 SQL 오류라서 이름이 맞는 부품이 없으면 코드 조건만
            }
            return cb.or(skuContains, root.get("sku").in(nameMatchedSkus));
        };
    }

    // LIKE 특수 문자 이스케이프: \ -> \\, % -> \%, _ -> \_ (\를 가장 먼저 바꿔야 새로 붙인 \가 다시 바뀌지 않는다)
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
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
