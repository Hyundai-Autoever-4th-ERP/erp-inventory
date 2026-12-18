package erp.inventory.stock.domain.receipt;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InboundReceiptRepository extends JpaRepository<InboundReceipt, String> {

    // 입고 번호 선점 + 받는 창고 기록. 1이면 이 요청이 처음 처리, 0이면 이미 처리된 번호(기존 행은 바뀌지 않는다).
    // 같은 번호를 다른 트랜잭션이 처리 중(커밋 전)이면, 그 트랜잭션이 끝날 때까지 여기서 기다린다.
    @Modifying
    @Query(value = """
            INSERT INTO inbound_receipts (reference_no, warehouse_code, created_at)
            VALUES (:referenceNo, :warehouseCode, now())
            ON CONFLICT (reference_no) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("referenceNo") String referenceNo,
                       @Param("warehouseCode") String warehouseCode);
}
