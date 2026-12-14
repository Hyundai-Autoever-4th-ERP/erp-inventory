package erp.inventory.stock.domain;


import jakarta.persistence.criteria.Path;
import org.springframework.data.jpa.domain.Specification;

/*
 * 재고 목록 검색 조건.
 * Specification 하나가 WHERE 조건 하나. 필요한 것만 골라 AND로 묶는다 (StockService 참고).
 * root.get("필드명")의 이름은 DB 컬럼명이 아니라 엔티티 필드명이다.
 */
public final class StockSpecifications {

    private StockSpecifications() {
    }

    // WHERE warehouse_code = ?
    public static Specification<Stock> warehouseCodeEquals(String warehouseCode) {
        return (root, query, cb) -> cb.equal(root.get("warehouseCode"), warehouseCode);
    }

    // WHERE lower(sku) LIKE '%keyword%' (부분 일치, 대소문자 무시)
    public static Specification<Stock> skuContains(String keyword) {
        return (root, query, cb) -> cb.like(cb.lower(root.get("sku")), "%" + keyword.toLowerCase() + "%");
    }

    // 상태 조건. StockStatus.of()와 같은 규칙을 SQL 조건으로 표현한다.
    public static Specification<Stock> statusIs(StockStatus status) {
        return (root, query, cb) -> {
            Path<Integer> current = root.get("currentStock");
            Path<Integer> safety = root.get("safetyStock");
            return switch (status) {
                case GONE -> cb.equal(current, 0);                                                   // 현재고 = 0
                case WARN -> cb.and(cb.greaterThan(current, 0), cb.lessThan(current, safety));       // 0 < 현재고 < 안전재고
                case OK -> cb.and(cb.greaterThan(current, 0), cb.greaterThanOrEqualTo(current, safety)); // 현재고 >= 안전재고 (0 제외)
            };
        };
    }
}
