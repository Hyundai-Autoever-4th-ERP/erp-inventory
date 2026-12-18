package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.dto.movement.MovementResponse;
import erp.inventory.stock.application.dto.movement.MovementSearchRequest;
import erp.inventory.stock.application.dto.movement.MovementSort;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static erp.inventory.stock.domain.movement.StockMovementSpecifications.createdAtBetween;
import static erp.inventory.stock.domain.movement.StockMovementSpecifications.keywordMatches;
import static erp.inventory.stock.domain.movement.StockMovementSpecifications.movementTypeIn;
import static erp.inventory.stock.domain.movement.StockMovementSpecifications.referenceNoEquals;
import static erp.inventory.stock.domain.movement.StockMovementSpecifications.skuEquals;
import static erp.inventory.stock.domain.movement.StockMovementSpecifications.warehouseCodeIn;

/*
 * 재고 이동 이력 조회 서비스.
 *
 * 트랜잭션: 클래스에 @Transactional을 붙이지 않는다. (StockService와 같은 이유)
 *   부품명과 통합 검색 때문에 Item 서비스를 부른다. 트랜잭션 안에서 부르면 응답을 기다리는 내내 DB 커넥션을 잡고 있다.
 *   그래서 Item은 트랜잭션 밖에서 먼저 부르고, DB 조회(이력 한 페이지, 창고명)만 짧은 읽기 트랜잭션으로 묶는다.
 */
@Service
@RequiredArgsConstructor
public class MovementService {

    private final StockMovementRepository stockMovementRepository;
    private final WarehouseRepository warehouseRepository;
    private final ItemClient itemClient;
    private final PlatformTransactionManager transactionManager;

    // M1. 재고 이동 이력 (통합 검색, 기간, 창고, 부품, 유형, 처리 번호, 정렬, 페이지)
    public PageResponse<MovementResponse> getMovements(AuthUser loginUser, MovementSearchRequest request) {
        // 1. 조회할 창고 (S1과 같은 규칙: 지점 사용자는 자기 창고로 고정. 빈 목록 = 전체)
        List<String> warehouseCodes = WarehouseAccess.resolveWarehouseCodes(loginUser, request.warehouseCodes());

        // 2. 부품명 (Item 서비스, 비활성 부품 포함). 트랜잭션 밖 -> 응답을 기다리는 동안 DB 커넥션을 잡지 않는다
        //    Item 장애면 여기서 503 (부품명을 보여줄 수 없고, 이름 검색도 할 수 없다. 재고 목록 S1과 같은 처리)
        Map<String, String> itemNameBySku = itemClient.findAll().stream()
                .collect(Collectors.toMap(ItemInfo::sku, ItemInfo::name, (first, second) -> first));

        // 3. 조건 모으기: 기간은 항상, 나머지는 값이 있을 때만
        List<Specification<StockMovement>> conditions = new ArrayList<>();
        conditions.add(createdAtBetween(request.fromInclusive(), request.toExclusive()));
        if (!warehouseCodes.isEmpty()) {
            conditions.add(warehouseCodeIn(warehouseCodes));
        }
        if (request.keyword() != null) {
            // 부품명은 DB에 없으므로 Item 목록에서 이름이 맞는 품번을 먼저 고른다 (부품 약 40개라 메모리 비교로 충분)
            conditions.add(keywordMatches(request.keyword(), skusWhoseNameContains(itemNameBySku, request.keyword())));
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

        // 4. 정렬 + 페이지 (DB에서 처리한다. 이력은 계속 쌓이므로 S1처럼 전부 읽어 메모리에서 자를 수 없다)
        Pageable pageable = PageRequest.of(request.page(), request.size(), toSort(request.sort(), request.direction()));

        // 5. DB 조회만 짧은 읽기 트랜잭션으로: 이력 한 페이지(+ 전체 개수), 창고명
        //    창고명은 비활성 창고까지 모두 (이력은 과거 사실이라 지금 비활성이어도 이름을 보여준다)
        MovementSnapshot snapshot = readOnly(() -> new MovementSnapshot(
                stockMovementRepository.findAll(Specification.allOf(conditions), pageable),
                warehouseRepository.findAll().stream()
                        .collect(Collectors.toMap(Warehouse::getCode, Warehouse::getName))));

        // 6. 응답 행으로 변환 (트랜잭션이 끝난 뒤). 이름을 모르면 null
        Page<MovementResponse> page = snapshot.movements().map(movement -> MovementResponse.of(movement,
                itemNameBySku.get(movement.getSku()),
                snapshot.warehouseNameByCode().get(movement.getWarehouseCode())));
        return PageResponse.from(page);
    }

    // 부품명에 검색어가 들어 있는 품번들 (대소문자 무시. S1 통합 검색과 같은 비교)
    private static Set<String> skusWhoseNameContains(Map<String, String> itemNameBySku, String keyword) {
        String lowerKeyword = keyword.toLowerCase(Locale.ROOT);
        return itemNameBySku.entrySet().stream()
                .filter(entry -> entry.getValue() != null
                        && entry.getValue().toLowerCase(Locale.ROOT).contains(lowerKeyword))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    // 정렬 기준 -> ORDER BY. 마지막에 항상 id를 붙여 순서를 하나로 고정한다
    // (id는 유일하므로 페이지가 바뀌어도 행이 흔들리거나 겹치지 않는다)
    // - 일시 정렬: id도 같은 방향. 오름차순은 저장된 순서 그대로, 내림차순은 정확히 그 반대
    //   (한 번에 여러 부품을 처리해 같은 시각이 되어도, 오름차순이면 처리한 순서대로 보인다)
    //   예: direction=ASC -> ORDER BY created_at ASC, id ASC
    // - 다른 기준: 같은 값이면 최신순 (일시 내림차순, 같은 시각이면 id 역순)
    //   예: sort=QUANTITY, direction=ASC -> ORDER BY quantity_change ASC, created_at DESC, id DESC
    private static Sort toSort(MovementSort sort, Sort.Direction direction) {
        if (sort == MovementSort.CREATED_AT) {
            return Sort.by(direction, "createdAt", "id");  // 일시 정렬은 id도 같은 방향 (기본: 최신순)
        }
        return Sort.by(direction, sort.property()).and(Sort.by(Sort.Direction.DESC, "createdAt", "id"));
    }

    // 읽기 전용 트랜잭션 안에서 work를 실행하고 결과를 돌려준다 (StockService.readOnly와 같은 방식)
    private <T> T readOnly(Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template.execute(status -> work.get());
    }

    // 트랜잭션 안에서 읽은 값 묶음
    private record MovementSnapshot(Page<StockMovement> movements, Map<String, String> warehouseNameByCode) {
    }
}
