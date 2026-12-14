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

    // LIKE 이스케이프 문자 (역슬래시 1개. 자바 문자 리터럴에서는 '\\'로 쓴다)
    // 꼭 지정해야 한다: 지정하지 않으면 Hibernate가 "이스케이프 없음"으로 보내서 \도 그냥 글자가 된다.
    private static final char LIKE_ESCAPE = '\\';

    // WHERE lower(sku) LIKE '%keyword%' ESCAPE '\' (부분 일치, 대소문자 무시)
    // 입력값의 %, _, \는 와일드카드가 아니라 글자 그대로 비교한다 (예: "_" 검색 -> 밑줄이 들어 있는 sku만)
    public static Specification<Stock> skuContains(String keyword) {
        String pattern = "%" + escapeLike(keyword.toLowerCase()) + "%";
        return (root, query, cb) -> cb.like(cb.lower(root.get("sku")), pattern, LIKE_ESCAPE);
    }

    // LIKE 특수문자 앞에 이스케이프 문자를 붙인다: \ -> \\, % -> \%, _ -> \_
    // 이스케이프 문자(\)를 가장 먼저 바꾼다. 나중에 바꾸면 앞에서 붙인 \까지 다시 바뀐다 ("_" -> "\_" -> "\\_").
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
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
