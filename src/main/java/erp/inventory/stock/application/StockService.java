package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.dto.StockResponse;
import erp.inventory.stock.application.dto.StockSearchRequest;
import erp.inventory.stock.application.dto.StockSort;
import erp.inventory.stock.domain.LastAdjustment;
import erp.inventory.stock.domain.MovementType;
import erp.inventory.stock.domain.Stock;
import erp.inventory.stock.domain.StockMovementRepository;
import erp.inventory.stock.domain.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/*
 * 재고 조회 서비스.
 *
 * 트랜잭션: 클래스에 @Transactional을 붙이지 않는다.
 *   Item 호출(다른 서비스 HTTP, 최대 연결 3초 + 응답 5초)을 트랜잭션 안에서 하면 응답을 기다리는 내내 DB 커넥션을 잡고 있다.
 *   -> Item이 느려지면 커넥션 풀이 바닥나 Item과 상관없는 다른 요청까지 커넥션을 기다린다.
 *   그래서 Item은 트랜잭션 밖에서 먼저 부르고, DB 조회만 짧은 읽기 트랜잭션(readOnly)으로 묶는다.
 */
@Service
@RequiredArgsConstructor
public class StockService {

    // demo.sql 초기 재고 시드 이력의 처리 번호. 사람이 한 조정이 아니므로 "최근 조정일"에서 뺀다
    private static final String INITIAL_STOCK_REFERENCE_NO = "INITIAL-STOCK";

    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final WarehouseRepository warehouseRepository;
    private final ItemClient itemClient;
    private final PlatformTransactionManager transactionManager;

    // S1. 재고 목록 (통합 검색, 창고, 상태, 정렬, 페이지)
    // 부품명은 Item 서비스에 있어서 DB에서 이름으로 검색, 정렬할 수 없다.
    // -> 조회 범위(창고)의 재고를 모두 읽고, 검색, 필터, 정렬, 페이지 나누기는 메모리에서 한다.
    //    재고 행은 최대 "창고 수 x 부품 수"(현재 801행)라서 한 번에 읽어도 부담이 작다.
    public PageResponse<StockResponse> getStocks(AuthUser loginUser, StockSearchRequest request) {
        // 1. 조회할 창고 (지점 사용자는 자기 창고로 고정. 빈 목록 = 전체)
        List<String> warehouseCodes = resolveWarehouseCodes(loginUser, request.warehouseCodes());

        // 2. 부품명 (Item 서비스). 트랜잭션 밖 -> 응답을 기다리는 동안 DB 커넥션을 잡지 않는다
        Map<String, String> itemNameBySku = itemClient.findAll().stream()
                .collect(Collectors.toMap(ItemInfo::sku, ItemInfo::name, (first, second) -> first));

        // 3. DB 조회만 짧은 읽기 트랜잭션으로: 재고 행, 창고명, 최근 조정일
        StockSnapshot snapshot = readOnly(() -> new StockSnapshot(
                warehouseCodes.isEmpty()
                        ? stockRepository.findAll()
                        : stockRepository.findAllByWarehouseCodeIn(warehouseCodes),
                warehouseRepository.findAll().stream()
                        .collect(Collectors.toMap(Warehouse::getCode, Warehouse::getName)),
                stockMovementRepository.findLastAdjustments(MovementType.ADJUST, INITIAL_STOCK_REFERENCE_NO).stream()
                        .collect(Collectors.toMap(
                                adjustment -> new StockKey(adjustment.getWarehouseCode(), adjustment.getSku()),
                                LastAdjustment::getLastAdjustedAt))));

        // 4. 응답 행으로 변환 -> 검색어, 상태 필터 -> 정렬 (트랜잭션이 끝난 뒤 메모리에서)
        List<StockResponse> rows = snapshot.stocks().stream()
                .map(stock -> StockResponse.of(stock,
                        itemNameBySku.get(stock.getSku()),
                        snapshot.warehouseNameByCode().get(stock.getWarehouseCode()),
                        snapshot.lastAdjustedAtByKey().get(new StockKey(stock.getWarehouseCode(), stock.getSku()))))
                .filter(row -> matchesKeyword(row, request.keyword()))
                .filter(row -> request.status() == null || row.status() == request.status())
                .sorted(comparator(request.sort(), request.direction()))
                .toList();

        // 5. 요청한 페이지만 잘라서 응답
        return PageResponse.of(rows, request.page(), request.size());
    }

    // 읽기 전용 트랜잭션 안에서 work를 실행하고 결과를 돌려준다 (트랜잭션이 끝나면 커넥션을 바로 반납)
    // @Transactional을 붙인 private 메서드로는 안 된다: 같은 클래스 안의 호출은 프록시를 거치지 않아 트랜잭션이 열리지 않는다.
    private <T> T readOnly(Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template.execute(status -> work.get());
    }

    // 소속 격리: HQ(ADMIN, HQ_MANAGER, HQ_STAFF)는 요청한 창고들(없으면 전체),
    // 지점(BRANCH_MANAGER, BRANCH_STAFF)은 자기 창고(tenancyCode)만. 다른 창고가 하나라도 있으면 403
    private List<String> resolveWarehouseCodes(AuthUser loginUser, List<String> requestedCodes) {
        if (!loginUser.hasAnyRole(Role.BRANCH_MANAGER, Role.BRANCH_STAFF)) {
            return requestedCodes;
        }
        String ownCode = loginUser.tenancyCode();  // 지점 사용자의 소속 코드 = 지점 창고 코드 (예: WH-BR-001)
        if (ownCode == null || requestedCodes.stream().anyMatch(code -> !code.equals(ownCode))) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return List.of(ownCode);
    }

    // 통합 검색: 부품 코드 또는 부품명에 검색어가 들어 있는가 (대소문자 무시)
    // DB의 LIKE가 아니라 자바 문자열 비교라서 %, _, \도 글자 그대로 비교된다.
    private static boolean matchesKeyword(StockResponse row, String keyword) {
        if (keyword == null) {
            return true;
        }
        String lowerKeyword = keyword.toLowerCase(Locale.ROOT);
        return row.sku().toLowerCase(Locale.ROOT).contains(lowerKeyword)
                || (row.itemName() != null && row.itemName().toLowerCase(Locale.ROOT).contains(lowerKeyword));
    }

    // 정렬 기준 -> 비교 규칙. 같은 값이면 부품 코드 -> 창고 코드 순 (방향과 상관없이 고정)
    // (창고 코드 + 부품 코드는 함께 유일하므로 순서가 항상 하나로 정해진다 -> 페이지가 바뀌어도 행이 흔들리지 않는다)
    private static Comparator<StockResponse> comparator(StockSort sort, Sort.Direction direction) {
        Comparator<StockResponse> primary = switch (sort) {
            case ITEM_NAME -> by(StockResponse::itemName, direction);
            case SKU -> by(StockResponse::sku, direction);
            case WAREHOUSE -> by(StockResponse::warehouseCode, direction);
            case CURRENT_STOCK -> by(StockResponse::currentStock, direction);
            case SAFETY_STOCK -> by(StockResponse::safetyStock, direction);
            case SAFETY_RATIO -> by(StockService::safetyRatio, direction);
            case STATUS -> by(StockResponse::status, direction);
            case LAST_ADJUSTED_AT -> by(StockResponse::lastAdjustedAt, direction);
        };
        return primary.thenComparing(StockResponse::sku).thenComparing(StockResponse::warehouseCode);
    }

    // key 값으로 비교. 값이 없으면(null: 부품명 없음, 조정 이력 없음, 안전재고 미설정) 방향과 상관없이 맨 뒤
    private static <T extends Comparable<? super T>> Comparator<StockResponse> by(
            Function<StockResponse, T> key, Sort.Direction direction) {
        Comparator<T> order = direction.isAscending() ? Comparator.naturalOrder() : Comparator.reverseOrder();
        return Comparator.comparing(key, Comparator.nullsLast(order));
    }

    // 안전재고 대비 = 현재고 / 안전재고. 안전재고 미설정(0)이면 비교할 기준이 없으므로 null
    private static Double safetyRatio(StockResponse row) {
        return (row.safetyStock() == 0) ? null : (double) row.currentStock() / row.safetyStock();
    }

    // 재고 행을 찾는 키 (창고 코드 + 부품 코드)
    private record StockKey(String warehouseCode, String sku) {
    }

    // 재고 목록에 필요한 DB 조회 결과 (한 트랜잭션에서 읽은 값을 묶어서 밖으로 꺼낸다)
    private record StockSnapshot(List<Stock> stocks,
                                 Map<String, String> warehouseNameByCode,
                                 Map<StockKey, Instant> lastAdjustedAtByKey) {
    }
}
