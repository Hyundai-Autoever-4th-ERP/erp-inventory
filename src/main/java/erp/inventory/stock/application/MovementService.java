package erp.inventory.stock.application;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.dto.MovementResponse;
import erp.inventory.stock.application.dto.MovementSearchRequest;
import erp.inventory.stock.domain.StockMovement;
import erp.inventory.stock.domain.StockMovementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static erp.inventory.stock.domain.StockMovementSpecifications.createdAtBetween;
import static erp.inventory.stock.domain.StockMovementSpecifications.movementTypeIn;
import static erp.inventory.stock.domain.StockMovementSpecifications.referenceNoEquals;
import static erp.inventory.stock.domain.StockMovementSpecifications.skuEquals;
import static erp.inventory.stock.domain.StockMovementSpecifications.warehouseCodeIn;

/*
 * 재고 이동 이력 조회 서비스.
 * 외부 서비스(Item) 호출이 없고 DB 조회만 하므로 메서드 전체를 읽기 트랜잭션으로 둔다.
 * (StockService처럼 트랜잭션을 나눌 필요가 없다)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MovementService {

    private final StockMovementRepository stockMovementRepository;

    // M1. 재고 이동 이력 (기간, 창고, 부품, 사유, 처리 번호, 페이지)
    public PageResponse<MovementResponse> getMovements(AuthUser loginUser, MovementSearchRequest request) {
        // 1. 조회할 창고 (S1과 같은 규칙: 지점 사용자는 자기 창고로 고정. 빈 목록 = 전체)
        List<String> warehouseCodes = WarehouseAccess.resolveWarehouseCodes(loginUser, request.warehouseCodes());

        // 2. 조건 모으기: 기간은 항상, 나머지는 값이 있을 때만
        List<Specification<StockMovement>> conditions = new ArrayList<>();
        conditions.add(createdAtBetween(request.fromInclusive(), request.toExclusive()));
        if (!warehouseCodes.isEmpty()) {
            conditions.add(warehouseCodeIn(warehouseCodes));
        }
        if (request.sku() != null) {
            conditions.add(skuEquals(request.sku()));
        }
        if (!request.movementTypes().isEmpty()) {
            conditions.add(movementTypeIn(request.movementTypes()));
        }
        if (request.referenceNo() != null) {
            conditions.add(referenceNoEquals(request.referenceNo()));
        }

        // 3. 정렬: 최신순. 같은 시각이면 id 역순 (id는 유일하므로 페이지가 바뀌어도 순서가 흔들리지 않는다)
        //    부품 상세(S3)의 최근 이동 5건과 같은 순서
        Pageable pageable = PageRequest.of(request.page(), request.size(),
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));

        // 4. 조회 (한 페이지 내용 + 전체 개수). S1과 달리 DB에서 정렬, 페이지를 처리한다 (이력은 계속 쌓이므로)
        Page<MovementResponse> page = stockMovementRepository.findAll(Specification.allOf(conditions), pageable)
                .map(MovementResponse::from);
        return PageResponse.from(page);
    }
}
