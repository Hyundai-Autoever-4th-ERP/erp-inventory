package erp.inventory.stock.domain.adjustment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdjustmentReceiptRepository extends JpaRepository<AdjustmentReceipt, String> {

    // 요청 키 선점 + 요청 내용 기록. 1이면 이 요청이 처음 처리, 0이면 이미 처리된 키(기존 행은 바뀌지 않는다).
    // 같은 키를 다른 트랜잭션이 처리 중(커밋 전)이면, 그 트랜잭션이 끝날 때까지 여기서 기다린다.
    //   -> 같은 키의 동시 요청도 순서대로: 앞 요청이 커밋하면 0(재요청), 롤백하면 1(처음 처리)
    @Modifying
    @Query(value = """
            INSERT INTO adjustment_receipts (idempotency_key, adjustment_no, warehouse_code, sku, adjustment_type,
                                             quantity, expected_current_stock, reason, memo, performed_by, created_at)
            VALUES (:idempotencyKey, :adjustmentNo, :warehouseCode, :sku, :adjustmentType,
                    :quantity, :expectedCurrentStock, :reason, :memo, :performedBy, now())
            ON CONFLICT (idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("idempotencyKey") String idempotencyKey,
                       @Param("adjustmentNo") String adjustmentNo,
                       @Param("warehouseCode") String warehouseCode,
                       @Param("sku") String sku,
                       @Param("adjustmentType") String adjustmentType,
                       @Param("quantity") int quantity,
                       @Param("expectedCurrentStock") int expectedCurrentStock,
                       @Param("reason") String reason,
                       @Param("memo") String memo,
                       @Param("performedBy") String performedBy);
}
