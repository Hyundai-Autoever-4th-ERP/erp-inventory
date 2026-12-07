package erp.inventory.warehouse.domain;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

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
}
