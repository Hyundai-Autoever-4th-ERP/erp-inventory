package erp.inventory.client.item;

import java.util.List;

/*
 * Item 서비스 호출. 서비스 코드는 이 인터페이스만 알고, HTTP 호출 방식은 구현체에 숨긴다.
 * - HttpItemClient: 실제 Item 서비스 호출 (개발 서버, 테스트)
 * - FixedItemClient: 고정 데이터 (local 프로필, 내 PC에는 Item 서비스가 없으므로)
 */
public interface ItemClient {

    // 등록된 부품 전체 (활성, 비활성 모두). 부품 수가 적어서(약 40개) 한 번에 받는다.
    List<ItemInfo> findAll();
}
