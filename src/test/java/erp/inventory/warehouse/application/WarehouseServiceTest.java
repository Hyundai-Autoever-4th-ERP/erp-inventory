package erp.inventory.warehouse.application;

import static org.assertj.core.api.Assertions.assertThat;

import erp.inventory.warehouse.application.dto.WarehouseResponse;
import erp.inventory.warehouse.application.dto.WarehouseSearchRequest;
import erp.inventory.warehouse.domain.WarehouseType;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/*
 * 서비스가 엔티티를 DTO로 올바르게 변환하는지 검증한다.
 * (정렬은 리포지토리 테스트에서 이미 검증했으므로 여기서는 변환 결과에 집중)
 */
@SpringBootTest
class WarehouseServiceTest {

    @Autowired
    private WarehouseService warehouseService;

    @Test
    @DisplayName("창고 목록을 응답 DTO로 변환해 반환한다")
    void getWarehouses() {
        List<WarehouseResponse> warehouses = warehouseService.getWarehouses(WarehouseSearchRequest.all());

        // 본사 창고: 유형이 HQ이고, 공급 창고가 없다.
        WarehouseResponse hq = findByCode(warehouses, "WH-HQ-001");
        assertThat(hq.type()).isEqualTo(WarehouseType.HQ);
        assertThat(hq.supplyWarehouseCode()).isNull();

        // 지점 창고: 유형이 BRANCH이고, 서울 본사 창고에서 공급받는다.
        WarehouseResponse branch = findByCode(warehouses, "WH-BR-001");
        assertThat(branch.type()).isEqualTo(WarehouseType.BRANCH);
        assertThat(branch.supplyWarehouseCode()).isEqualTo("WH-HQ-001");
    }

    // 목록에서 코드로 창고 하나를 찾는다. 없으면 예외 -> 테스트 실패
    private WarehouseResponse findByCode(List<WarehouseResponse> warehouses, String code) {
        return warehouses.stream()
                .filter(warehouse -> warehouse.code().equals(code))
                .findFirst()
                .orElseThrow();
    }
}
