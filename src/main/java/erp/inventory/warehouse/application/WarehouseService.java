package erp.inventory.warehouse.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*
 * 창고 서비스.
 */
@Service                        // 스프링 빈으로 등록
@RequiredArgsConstructor        // final 필드를 받는 생성자 생성 -> 생성자 주입
@Transactional(readOnly = true) // 클래스 전체 기본값: 읽기 전용 트랜잭션
public class WarehouseService {

    private final WarehouseRepository warehouseRepository;

    // 창고 목록 조회 (API W2). 코드 오름차순
    public List<WarehouseResponse> getWarehouses() {
        return warehouseRepository.findAllByOrderByCodeAsc().stream()
                .map(WarehouseResponse::from)   // 엔티티 하나하나를 DTO로 변환
                .toList();
    }

    // W3. 창고 상세 조회. 없으면 WAREHOUSE_NOT_FOUND 예외
    public WarehouseResponse getWarehouse(Long warehouseId) {
        Warehouse warehouse = warehouseRepository.findById(warehouseId)  // Optional<Warehouse> 반환
                .orElseThrow(() -> new BusinessException(ErrorCode.WAREHOUSE_NOT_FOUND));
        return WarehouseResponse.from(warehouse);
    }
}
