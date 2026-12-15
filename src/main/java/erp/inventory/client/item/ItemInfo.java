package erp.inventory.client.item;

/*
 * Item 서비스에서 받아 오는 부품 정보 (재고 화면의 부품명 표시, 이름 검색, 이름 정렬에 사용)
 * Inventory는 부품을 sku로만 저장하므로, 이름과 분류는 Item이 원본이다.
 */
public record ItemInfo(
        String sku,
        String name,         // 부품명 (예: 브레이크 패드 (전륜))
        String category,     // 분류 (예: 제동)
        boolean active       // 거래 중인 부품인가 (비활성 부품도 재고 화면에는 보인다)
) {
}
