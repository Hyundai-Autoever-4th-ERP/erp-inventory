package erp.inventory.stock.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    // 같은 처리 번호의 이력 조회 (중복 요청이면 재고는 건드리지 않고 이 이력으로 기존 결과를 만든다)
    // WHERE reference_no = ? AND movement_type = ? ORDER BY sku
    List<StockMovement> findAllByReferenceNoAndMovementTypeOrderBySkuAsc(String referenceNo, MovementType movementType);
}
