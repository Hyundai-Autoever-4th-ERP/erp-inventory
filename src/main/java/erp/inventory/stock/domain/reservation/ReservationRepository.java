package erp.inventory.stock.domain.reservation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    // 예약 번호 선점. 1이면 이 요청이 처음 예약, 0이면 이미 예약된 번호.
    // 같은 번호를 다른 트랜잭션이 예약 중(커밋 전)이면, 그 트랜잭션이 끝날 때까지 여기서 기다린다.
    @Modifying
    @Query(value = """
            INSERT INTO reservations (reference_no, warehouse_code, status, reserved_by, created_at, updated_at)
            VALUES (:referenceNo, :warehouseCode, 'RESERVED', :reservedBy, now(), now())
            ON CONFLICT (reference_no) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("referenceNo") String referenceNo,
                       @Param("warehouseCode") String warehouseCode,
                       @Param("reservedBy") String reservedBy);

    Optional<Reservation> findByReferenceNo(String referenceNo);

    // 확정/해제용 비관적 락 조회 (SELECT ... FOR UPDATE)
    // 같은 예약에 확정과 해제가 동시에 오면 한쪽은 기다렸다가 바뀐 상태를 보고 판단한다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Long id);
}
