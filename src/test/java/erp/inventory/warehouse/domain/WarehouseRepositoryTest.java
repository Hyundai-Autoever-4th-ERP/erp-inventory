package erp.inventory.warehouse.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/*
 * 실제 로컬 DB(master.sql로 적재된 창고 데이터)에 붙어서 리포지토리를 검증한다.
 * 기존 InventoryApplicationTest와 같은 방식(@SpringBootTest)을 따른다.
 */
@SpringBootTest
class WarehouseRepositoryTest {

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Test
    @DisplayName("창고 목록을 코드 오름차순으로 조회한다")
    void findAllByOrderByCodeAsc() {
        List<Warehouse> warehouses = warehouseRepository.findAllByOrderByCodeAsc();

        // 마스터 데이터가 있으니 비어 있으면 안 된다
        assertThat(warehouses).isNotEmpty();
        // 코드 순으로 정렬되어 있어야 한다

        assertThat(warehouses).isSortedAccordingTo(Comparator.comparing(Warehouse::getCode));
        // 본사, 지점 창고가 모두 매핑되어 조회된다
        assertThat(warehouses).extracting(Warehouse::getCode).contains("WH-HQ-001", "WH-BR-001");
    }
}
