package erp.inventory.stock.domain.stock;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StockRepository extends JpaRepository<Stock, Long> {

    // WHERE warehouse_code IN (...) : 재고 목록(S1)에서 조회할 창고들의 재고
    List<Stock> findAllByWarehouseCodeIn(Collection<String> warehouseCodes);

    interface WarehouseStockRow {
        Stock getStock();
        String getWarehouseName();
    }

    @Query("""
            select s as stock, w.name as warehouseName
            from Stock s join Warehouse w on w.code = s.warehouseCode
            where s.sku = :sku and (:warehouseCode is null or s.warehouseCode = :warehouseCode)
            order by s.warehouseCode
            """)
    List<WarehouseStockRow> findItemStocks(@Param("sku") String sku, @Param("warehouseCode") String warehouseCode);

    // 창고, 부품으로 재고 행 하나 (재고 조정 재요청의 응답용. 잠그지 않는 일반 조회)
    Optional<Stock> findByWarehouseCodeAndSku(String warehouseCode, String sku);

    // 재고 행이 없으면 0으로 만들고, 이미 있으면 아무것도 하지 않는다.
    // 처음 입고되는 부품은 잠글 행이 없으므로, 락을 걸기 전에 "행이 반드시 있도록" 보장하는 용도.
    // 동시에 두 요청이 같은 행을 만들려 해도 UNIQUE(warehouse_code, sku) 덕분에 하나만 생긴다.
    // ON CONFLICT는 PostgreSQL 문법이라 JPQL이 아닌 native query로 작성한다.
    @Modifying  // SELECT가 아닌 INSERT/UPDATE/DELETE 쿼리라는 표시 (반환값: 영향받은 행 수)
    @Query(value = """
            INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
            VALUES (:sku, :warehouseCode, 0, 0, 0)
            ON CONFLICT (warehouse_code, sku) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("warehouseCode") String warehouseCode, @Param("sku") String sku);

    // 출고와 같은 DB 정렬 순서로 잠근다. 재고가 있으면 잠금을 얻은 시점의 수량에 더한다.
    @Modifying
    @Query(value = """
            WITH incoming AS (
                SELECT * FROM unnest(CAST(:skus AS text[]), CAST(:quantities AS integer[])) AS i(sku, quantity)
            ), added AS (
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                SELECT sku, :warehouseCode, quantity, 0, 0 FROM incoming ORDER BY sku
                ON CONFLICT (warehouse_code, sku) DO UPDATE
                SET current_stock = stocks.current_stock + EXCLUDED.current_stock
                RETURNING sku, warehouse_code
            )
            INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type,
                                         reference_no, performed_by, performed_by_name, created_at)
            SELECT a.sku, a.warehouse_code, i.quantity, 'INBOUND',
                   :referenceNo, :performedBy, :performedByName, statement_timestamp()
            FROM added a JOIN incoming i ON i.sku = a.sku
            ORDER BY a.sku
            """, nativeQuery = true)
    int addInboundWithHistory(@Param("warehouseCode") String warehouseCode,
                              @Param("skus") String[] skus, @Param("quantities") Integer[] quantities,
                              @Param("referenceNo") String referenceNo, @Param("performedBy") String performedBy,
                              @Param("performedByName") String performedByName);

    // 실제로 차감한 행만 이력에 넣는다. 호출자가 이력 건수를 예약 품목 수와 대조한다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH locked AS (
                SELECT s.id, i.quantity
                FROM stocks s
                JOIN reservation_items i ON i.sku = s.sku
                WHERE i.reservation_id = :reservationId AND s.warehouse_code = :warehouseCode
                ORDER BY s.sku
                FOR NO KEY UPDATE OF s
            ), deducted AS (
                UPDATE stocks s
                SET current_stock = s.current_stock - l.quantity,
                    reserved_stock = s.reserved_stock - l.quantity
                FROM locked l
                WHERE s.id = l.id AND s.reserved_stock >= l.quantity AND s.current_stock >= l.quantity
                RETURNING s.sku, s.warehouse_code, l.quantity
            )
            INSERT INTO stock_movements (sku, warehouse_code, quantity_change, movement_type,
                                         reference_no, performed_by, performed_by_name, created_at)
            SELECT sku, warehouse_code, -quantity, 'OUTBOUND',
                   :referenceNo, :performedBy, :performedByName, statement_timestamp()
            FROM deducted ORDER BY sku
            """, nativeQuery = true)
    int deductReservedWithHistory(@Param("reservationId") Long reservationId,
                                  @Param("warehouseCode") String warehouseCode,
                                  @Param("referenceNo") String referenceNo, @Param("performedBy") String performedBy,
                                  @Param("performedByName") String performedByName);

    // 한 창고의 여러 부품 재고를 sku 순으로 비관적 락 조회 (SELECT ... ORDER BY sku FOR UPDATE)
    // 모든 요청이 같은 순서(sku 오름차순)로 잠그므로 서로 엇갈려 기다리는 데드락이 생기지 않는다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.warehouseCode = :warehouseCode and s.sku in :skus order by s.sku")
    List<Stock> findAllForUpdate(@Param("warehouseCode") String warehouseCode,
                                 @Param("skus") Collection<String> skus);
}
