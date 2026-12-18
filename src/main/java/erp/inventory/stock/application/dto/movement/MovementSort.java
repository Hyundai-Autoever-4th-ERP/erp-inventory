package erp.inventory.stock.application.dto.movement;

/*
 * 재고 이동 이력(M1) 정렬 기준. 화면의 컬럼 헤더 클릭에 대응한다. (기본: 일시 내림차순)
 * DB에서 정렬하므로 DB 컬럼(엔티티 필드)으로만 정렬할 수 있다:
 *   부품은 부품 코드, 창고는 창고 코드, 담당자는 사번 순 (이름은 다른 서비스나 다른 테이블에 있다)
 * 같은 값끼리는 최신순(일시 내림차순, 같은 시각이면 id 역순)으로 고정한다.
 * 단, 일시(CREATED_AT) 정렬은 같은 시각이면 id도 같은 방향으로 정렬한다 (MovementService 참고).
 */
public enum MovementSort {
    CREATED_AT("createdAt"),        // 일시 (기본)
    SKU("sku"),                     // 부품 코드
    WAREHOUSE("warehouseCode"),     // 창고 코드
    MOVEMENT_TYPE("movementType"),  // 유형 (코드 글자 순: ADJUST, INBOUND, OUTBOUND, TRANSFER)
    QUANTITY("quantityChange"),     // 수량 (부호 포함: -10 < -5 < +50)
    PERFORMED_BY("performedBy");    // 담당자 사번

    private final String property;  // 정렬할 엔티티 필드 이름 (StockMovement)

    MovementSort(String property) {
        this.property = property;
    }

    public String property() {
        return property;
    }
}
