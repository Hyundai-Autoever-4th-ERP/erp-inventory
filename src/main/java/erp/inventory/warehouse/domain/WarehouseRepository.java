package erp.inventory.warehouse.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/*
 * 창고 리포지토리.
 * JpaRepository<엔티티 타입, ID 타입>을 상속하면 Spring Data JPA가 구현체를 자동 생성한다.
 * save, findById, findAll 등 기본 메서드는 이미 포함되어 있다.
 */
public interface WarehouseRepository extends JpaRepository<Warehouse, Long> {

    // 메서드 이름으로 쿼리 생성: SELECT * FROM warehouses ORDER BY code ASC
    List<Warehouse> findAllByOrderByCodeAsc();
}
