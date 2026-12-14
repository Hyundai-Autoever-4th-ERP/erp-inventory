package erp.inventory.warehouse.domain;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/*
 * 창고 리포지토리.
 * JpaRepository<엔티티 타입, ID 타입>을 상속하면 Spring Data JPA가 구현체를 자동 생성한다.
 * save, findById, findAll 등 기본 메서드는 이미 포함되어 있다.
 */
public interface WarehouseRepository extends JpaRepository<Warehouse, Long> {

    // 메서드 이름으로 쿼리 생성: SELECT * FROM warehouses ORDER BY code ASC
    List<Warehouse> findAllByOrderByCodeAsc();

    // SELECT 1 ... WHERE code = ? : 같은 코드가 있는지만 확인 (중복 검사용)
    boolean existsByCode(String code);

    // WHERE code = ? : 공급 창고를 코드로 찾기 (없을 수 있으니 Optional)
    Optional<Warehouse> findByCode(String code);

    // 이 코드를 공급 창고로 쓰는 "활성" 창고가 있는지 확인 (본사 비활성화 가능 여부 검사용)
    // SELECT 1 ... WHERE supply_warehouse_code = ? AND active = true
    boolean existsBySupplyWarehouseCodeAndActiveTrue(String supplyWarehouseCode);

    // 비관적 락 조회: SELECT ... FOR UPDATE
    // 이 트랜잭션이 끝날 때까지 다른 트랜잭션은 같은 행을 수정하거나 FOR UPDATE로 읽을 수 없다(대기).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.code = :code")
    Optional<Warehouse> findByCodeForUpdate(@Param("code") String code);

    // 공유 락 조회: SELECT ... FOR SHARE
    // 여러 트랜잭션이 함께 잡을 수 있지만(입고까지는 서로 기다리지 않음),
    // 이 락이 있는 동안 FOR UPDATE(창고 수정, 비활성화)는 트랜잭션이 끝날 때까지 기다린다.
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from Warehouse w where w.code = :code")
    Optional<Warehouse> findByCodeForShare(@Param("code") String code);
}
