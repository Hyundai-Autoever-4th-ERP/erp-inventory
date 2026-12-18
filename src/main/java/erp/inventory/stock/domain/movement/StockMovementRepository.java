package erp.inventory.stock.domain.movement;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Collection;
import java.time.Instant;

// JpaSpecificationExecutor: 이동 이력 검색(M1)의 findAll(조건, 페이지) -> 조건을 값이 있는 것만 골라 조합한다
public interface StockMovementRepository extends JpaRepository<StockMovement, Long>, JpaSpecificationExecutor<StockMovement> {

    // 같은 처리 번호의 이력 조회 (중복 요청이면 재고는 건드리지 않고 이 이력으로 기존 결과를 만든다)
    // WHERE reference_no = ? AND movement_type = ? ORDER BY sku
    List<StockMovement> findAllByReferenceNoAndMovementTypeOrderBySkuAsc(String referenceNo, MovementType movementType);

    // 부품 상세(S3)의 최근 이동 5건: WHERE sku = ? AND warehouse_code IN (...) ORDER BY created_at DESC, id DESC LIMIT 5
    // id DESC: 같은 시각의 이력은 나중에 저장된 것을 먼저 (순서를 하나로 고정)
    List<StockMovement> findTop5BySkuAndWarehouseCodeInOrderByCreatedAtDescIdDesc(String sku, Collection<String> warehouseCodes);

    // 창고 x 부품별 가장 최근 조정 시각 (재고 목록의 "최근 조정일")
    // excludedReferenceNo: 이 번호의 이력은 빼고 계산한다 (초기 재고 시드는 사람이 한 조정이 아니므로)
    @Query("""
            select m.sku as sku, m.warehouseCode as warehouseCode, max(m.createdAt) as lastAdjustedAt
            from StockMovement m
            where m.movementType = :movementType and m.referenceNo <> :excludedReferenceNo
            group by m.sku, m.warehouseCode
            """)
    List<LastAdjustment> findLastAdjustments(@Param("movementType") MovementType movementType,
                                             @Param("excludedReferenceNo") String excludedReferenceNo);

    // 창고 x 부품 한 쌍의 가장 최근 조정 시각 (재고 단건 S2의 "최근 조정일"). 조정 이력이 없으면 null
    // 목록(S1)의 findLastAdjustments와 같은 규칙: 조정(ADJUST)만, 초기 재고 시드(excludedReferenceNo)는 뺀다
    @Query("""
            select max(m.createdAt)
            from StockMovement m
            where m.warehouseCode = :warehouseCode and m.sku = :sku
              and m.movementType = :movementType and m.referenceNo <> :excludedReferenceNo
            """)
    Instant findLastAdjustedAt(@Param("warehouseCode") String warehouseCode,
                               @Param("sku") String sku,
                               @Param("movementType") MovementType movementType,
                               @Param("excludedReferenceNo") String excludedReferenceNo);

    // 기간(from 이상, to 이하) 안의 이력 건수 (재고 KPI의 "최근 7일 조정")
    // warehouseCode가 null이면 전체 창고, 값이 있으면 그 창고만
    @Query("""
            select count(m)
            from StockMovement m
            where m.movementType = :movementType and m.referenceNo <> :excludedReferenceNo
              and m.createdAt >= :from and m.createdAt <= :to
              and (:warehouseCode is null or m.warehouseCode = :warehouseCode)
            """)
    long countBetween(@Param("movementType") MovementType movementType,
                      @Param("excludedReferenceNo") String excludedReferenceNo,
                      @Param("from") Instant from,
                      @Param("to") Instant to,
                      @Param("warehouseCode") String warehouseCode);
}
