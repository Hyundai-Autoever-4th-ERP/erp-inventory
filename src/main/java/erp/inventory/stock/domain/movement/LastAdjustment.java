package erp.inventory.stock.domain.movement;

import java.time.Instant;

/*
 * 창고 x 부품별 가장 최근 조정(ADJUST) 시각. StockMovementRepository.findLastAdjustments()의 결과 한 줄.
 * 인터페이스 프로젝션: 쿼리의 별칭(as sku, as warehouseCode, as lastAdjustedAt)이 getter 이름과 맞으면
 * Spring Data가 구현체를 만들어 값을 채운다. (엔티티 전체가 아니라 필요한 값만 읽는다)
 */
public interface LastAdjustment {

    String getSku();

    String getWarehouseCode();

    Instant getLastAdjustedAt();
}
