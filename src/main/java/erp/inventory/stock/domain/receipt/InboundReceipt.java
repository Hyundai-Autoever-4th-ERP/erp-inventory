package erp.inventory.stock.domain.receipt;


import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/*
 * 입고 처리 기록. 입고 번호(referenceNo)당 한 행.
 * "이 입고 번호는 이미 처리(또는 처리 중)"라는 표시로, 같은 번호가 두 번 반영되지 않게 한다.
 * 행 생성은 레포지토리의 insertIfAbsent(INSERT ... ON CONFLICT DO NOTHING)가 담당한다.
 */
@Entity
@Table(name = "inbound_receipts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundReceipt {

    // 입고 번호 자체가 기본 키 (자동 생성 id 없음)
    @Id
    @Column(name = "reference_no")
    private String referenceNo;

    // 받은 창고. 재요청 때 처음 요청과 창고가 같은지 비교한다 (모든 품목을 0개 받으면 입고 이력이 없으므로 여기서 비교)
    // 컬럼 추가 전에 처리된 번호 중 입고 이력이 없는 번호는 null
    @Column(name = "warehouse_code")
    private String warehouseCode;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
