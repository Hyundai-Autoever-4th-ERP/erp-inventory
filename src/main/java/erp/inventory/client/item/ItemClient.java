package erp.inventory.client.item;

import java.util.List;
import java.util.Optional;

/*
 * Item 서비스 호출. 서비스 코드는 이 인터페이스만 알고, HTTP 호출 방식은 구현체에 숨긴다.
 * - HttpItemClient: 실제 Item 서비스 호출 (개발 서버, 테스트)
 * - FixedItemClient: 고정 데이터 (local 프로필, 내 PC에는 Item 서비스가 없으므로)
 */
public interface ItemClient {

    // 등록된 부품 전체 (활성, 비활성 모두). 부품 수가 적어서(약 40개) 한 번에 받는다.
    List<ItemInfo> findAll();

    // 품번 하나 (활성, 비활성 모두). Item에 없으면 빈 Optional. 부품 상세처럼 한 품번만 필요할 때 쓴다
    Optional<ItemInfo> findBySku(String sku);

    // 활성 부품 수. Item에 건수만 한 번 요청한다 (목록을 여러 페이지로 나눠 읽으면 페이지 사이에 바뀐 값이 섞인다)
    long countActive();
}
