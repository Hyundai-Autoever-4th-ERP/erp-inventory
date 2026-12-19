package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.global.response.PageResponse;
import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.application.dto.dashboard.DashboardStockKpiResponse;
import erp.inventory.stock.application.dto.stock.ItemStockResponse;
import erp.inventory.stock.application.dto.stock.StockResponse;
import erp.inventory.stock.application.dto.stock.StockSearchRequest;
import erp.inventory.stock.application.dto.stock.StockSort;
import erp.inventory.stock.application.dto.stock.StockSummaryResponse;
import erp.inventory.stock.domain.movement.LastAdjustment;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.stock.domain.stock.StockStatus;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    // KPI "최근 7일 조정"의 기간 (오늘 포함)
    private static final int RECENT_ADJUSTMENT_DAYS = 7;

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
        List<String> warehouseCodes = WarehouseAccess.resolveWarehouseCodes(loginUser, request.warehouseCodes());

        // 2. 부품명 (Item 서비스). 트랜잭션 밖 -> 응답을 기다리는 동안 DB 커넥션을 잡지 않는다
        Map<String, String> itemNameBySku = itemClient.findAll().stream()
                .collect(Collectors.toMap(ItemInfo::sku, ItemInfo::name, (first, second) -> first));

        // 3. DB 조회만 짧은 읽기 트랜잭션으로: 재고 행, 창고명, 최근 조정일
        //    REPEATABLE_READ: 세 쿼리가 첫 쿼리 시점의 스냅샷을 함께 본다 (S2, S3와 같은 방식)
        //    기본(READ COMMITTED)이면 재고 행을 읽은 뒤 조정이 커밋될 때 "현재고는 조정 전, 최근 조정일은 조정 후"가 된다
        StockSnapshot snapshot = readOnly(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> new StockSnapshot(
                findStocks(warehouseCodes),
                warehouseNames(),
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

    // 재고 KPI (화면 상단 카드 4개). 검색 조건 없이 화면에 들어올 때 한 번 호출한다.
    // 범위: HQ는 전사, 지점은 자기 창고 (S1 목록과 같은 소속 격리 규칙)
    // 부족, 재고 없음은 재고 행 수로 센다 -> 카드를 눌러 목록을 상태로 필터링하면 같은 건수가 나온다
    // 트랜잭션: 목록과 같이 Item은 트랜잭션 밖, DB 조회(재고 행, 조정 건수)만 짧은 REPEATABLE_READ 읽기 트랜잭션
    //          (부족/재고 없음 건수와 최근 조정 건수가 같은 시점 기준이 되도록)
    public StockSummaryResponse getSummary(AuthUser loginUser) {
        // 1. 범위: 요청 창고 없이 격리 규칙만 적용 -> HQ는 빈 목록(전체), 지점은 [자기 창고]
        List<String> warehouseCodes = WarehouseAccess.resolveWarehouseCodes(loginUser, List.of());

        // 2. 활성 부품 (Item 서비스). 트랜잭션 밖 -> 응답을 기다리는 동안 DB 커넥션을 잡지 않는다
        Set<String> activeSkus = itemClient.findAll().stream()
                .filter(ItemInfo::active)
                .map(ItemInfo::sku)
                .collect(Collectors.toSet());

        // 3. DB 조회만 짧은 읽기 트랜잭션으로: 재고 행, 최근 7일 조정 건수 (초기 재고 등록 제외)
        SummarySnapshot snapshot = readSummarySnapshot(warehouseCodes);

        // 4. 카드 값 계산 (트랜잭션이 끝난 뒤 메모리에서)
        //    총 SKU: 범위 안 재고 행의 부품 중 Item에서 활성인 부품 (여러 창고에 있어도 1개)
        long totalSkuCount = snapshot.stocks().stream()
                .map(Stock::getSku)
                .filter(activeSkus::contains)
                .distinct()
                .count();
        //    부족, 재고 없음: 목록과 같은 상태 계산(Stock.getStatus)으로 센다
        long lowStockCount = countByStatus(snapshot.stocks(), StockStatus.WARN);
        long outOfStockCount = countByStatus(snapshot.stocks(), StockStatus.GONE);

        return new StockSummaryResponse(totalSkuCount, lowStockCount, outOfStockCount, snapshot.recentAdjustmentCount());
    }

    // 대시보드 재고 KPI 카드 4개 (HQ 전용 홈 화면). 범위는 항상 전사
    // 단위는 화면 안내서(DA-01) 기준 "SKU 수"라서 재고 조회 화면 KPI(창고별 재고 행 수)와 다르다
    // - 총 SKU: 활성 ItemMaster 수 (재고 행이 없는 활성 부품도 센다)
    // - 부족, 무재고: 그 상태인 재고 행의 품번 수. 같은 품번이 두 창고에서 부족해도 1개
    //   (카드를 눌러 이동한 재고 목록은 창고별 행이라 행 수가 카드 숫자보다 많을 수 있다)
    // - 최근 7일 조정: 조정 이력 건수 (재고 조회 화면 KPI와 같은 값)
    // Item 서비스 장애면 총 SKU만 null("—"), 나머지 3개는 정상 응답 (안내서: 장애난 카드만 "—")
    public DashboardStockKpiResponse getDashboardKpi() {
        // 1. 총 SKU: Item의 활성 부품 수. 트랜잭션 밖에서 호출 (응답을 기다리는 동안 DB 커넥션을 잡지 않는다)
        Long totalSkuCount = countActiveItems();

        // 2. DB 조회: 전사(빈 목록) 재고 행, 최근 7일 조정 건수
        SummarySnapshot snapshot = readSummarySnapshot(List.of());

        return new DashboardStockKpiResponse(
                totalSkuCount,
                countSkusByStatus(snapshot.stocks(), StockStatus.WARN),
                countSkusByStatus(snapshot.stocks(), StockStatus.GONE),
                snapshot.recentAdjustmentCount());
    }

    // 활성 부품 수 (Item에 건수만 요청 1번). Item 서비스 장애(503)면 null
    // 다른 오류(예: 토큰 문제 401)는 그대로 던진다 -> 카드 하나만 비우는 건 서비스 장애일 때뿐
    private Long countActiveItems() {
        try {
            return itemClient.countActive();
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.ITEM_SERVICE_UNAVAILABLE) {
                return null;
            }
            throw e;
        }
    }

    // S3. 부품 상세 (재고 조회 화면의 행 클릭 우측 패널)
    // 조회 범위(HQ 전사, 지점 자기 창고) 안에 그 부품의 재고가 없으면 404
    // -> 지점 사용자가 다른 지점에만 있는 부품을 직접 요청해도 "없음"으로 보인다 (존재 사실을 숨긴다)
    // 트랜잭션: DB 조회(재고, 최근 이동, 창고명)는 REPEATABLE_READ 읽기 트랜잭션 하나로 같은 시점을 보고,
    //          Item 호출은 그 트랜잭션이 끝난 뒤에 한다 (응답을 기다리는 동안 DB 커넥션을 잡지 않는다)
    public ItemStockResponse getItemStocks(AuthUser loginUser, String sku) {
        // 1. 조회 범위 (HQ는 빈 목록 = 전체, 지점은 [자기 창고])
        List<String> warehouseCodes = WarehouseAccess.resolveWarehouseCodes(loginUser, List.of());

        // 2. DB 조회: 범위 안의 창고별 재고(창고 코드 순) + 그 창고들의 최근 이동 5건 + 창고명
        //    기본 격리 수준(READ COMMITTED)은 쿼리마다 그 순간에 커밋된 데이터를 본다.
        //    -> 두 쿼리 사이에 입고가 커밋되면 "현재고 10 + 최근 이동에 +5"처럼 서로 다른 시점이 섞인다.
        //    REPEATABLE_READ는 트랜잭션의 첫 쿼리 시점 스냅샷을 끝까지 보므로 재고와 이력이 같은 시점이 된다.
        DetailSnapshot snapshot = readOnly(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
            String warehouseCode = warehouseCodes.isEmpty() ? null : warehouseCodes.getFirst();
            List<StockRepository.WarehouseStockRow> rows = stockRepository.findItemStocks(sku, warehouseCode);
            List<Stock> stocks = rows.stream().map(StockRepository.WarehouseStockRow::getStock).toList();
            if (stocks.isEmpty()) {
                return null;  // 범위 안에 재고 없음 -> 아래에서 404 (이력은 조회하지 않는다)
            }
            // 이력은 재고 행이 있는 창고에만 생긴다 -> 위에서 찾은 창고들의 이력만
            List<String> stockWarehouseCodes = stocks.stream().map(Stock::getWarehouseCode).toList();
            List<StockMovement> movements = stockMovementRepository
                    .findTop5BySkuAndWarehouseCodeInOrderByCreatedAtDescIdDesc(sku, stockWarehouseCodes);
            Map<String, String> names = rows.stream().collect(Collectors.toMap(
                    row -> row.getStock().getWarehouseCode(), StockRepository.WarehouseStockRow::getWarehouseName));
            return new DetailSnapshot(stocks, movements, names);
        });
        if (snapshot == null) {
            throw new BusinessException(ErrorCode.STOCK_NOT_FOUND);
        }

        // 3. 부품 정보 (Item, 트랜잭션 밖). 그 품번 하나만 조회한다. 없으면 이름, 분류 null, 비활성으로 응답
        ItemInfo item = itemClient.findBySku(sku).orElse(null);

        return ItemStockResponse.of(sku, item, snapshot.stocks(), snapshot.warehouseNameByCode(), snapshot.movements());
    }

    // S2. 재고 단건 (재고 id로 한 행). 응답은 재고 목록(S1)의 한 행과 같은 형식
    // 화면이나 다른 서비스가 목록에서 받은 id로 그 행의 최신 값만 다시 읽을 때 쓴다.
    // 트랜잭션: DB 조회(재고, 창고명, 최근 조정일)는 REPEATABLE_READ 읽기 트랜잭션 하나로 같은 시점을 보고,
    //          Item 호출은 그 트랜잭션이 끝난 뒤에 한다 (응답을 기다리는 동안 커넥션을 잡지 않는다. S3와 같은 방식)
    public StockResponse getStock(AuthUser loginUser, Long stockId) {
        // 1. DB 조회. 없는 id면 404
        //    기본 격리 수준(READ COMMITTED)은 쿼리마다 그 순간에 커밋된 데이터를 본다.
        //    -> 재고를 읽은 뒤 조정이 커밋되면 "현재고는 조정 전, 최근 조정일은 조정 후"처럼 시점이 섞인다 (리뷰에서 재현)
        //    REPEATABLE_READ는 첫 쿼리 시점의 스냅샷을 끝까지 보므로 수량, 상태, 최근 조정일이 같은 시점이 된다
        StockRowSnapshot snapshot = readOnly(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> stockRepository.findById(stockId)
                .map(stock -> new StockRowSnapshot(
                        stock,
                        warehouseRepository.findByCode(stock.getWarehouseCode()).map(Warehouse::getName).orElse(null),
                        stockMovementRepository.findLastAdjustedAt(stock.getWarehouseCode(), stock.getSku(),
                                MovementType.ADJUST, INITIAL_STOCK_REFERENCE_NO)))
                .orElse(null));
        if (snapshot == null) {
            throw new BusinessException(ErrorCode.STOCK_NOT_FOUND);
        }
        Stock stock = snapshot.stock();

        // 2. 소속 격리: 지점 사용자는 자기 창고의 재고만 (다른 창고면 403, S1, M1과 같은 규칙)
        //    Item을 부르기 전에 검사한다 (볼 수 없는 재고 때문에 다른 서비스를 부르지 않는다)
        WarehouseAccess.resolveWarehouseCodes(loginUser, List.of(stock.getWarehouseCode()));

        // 3. 부품명 (Item, 트랜잭션 밖). 그 품번 하나만 조회한다. Item에 없으면 null, Item 장애면 503 (S3와 같다)
        String itemName = itemClient.findBySku(stock.getSku()).map(ItemInfo::name).orElse(null);

        return StockResponse.of(stock, itemName, snapshot.warehouseName(), snapshot.lastAdjustedAt());
    }

    // 창고 코드 -> 창고명 (트랜잭션 안에서 부른다)
    private Map<String, String> warehouseNames() {
        return warehouseRepository.findAll().stream()
                .collect(Collectors.toMap(Warehouse::getCode, Warehouse::getName));
    }

    // 창고 목록의 재고 행 (빈 목록 = 전체 창고). 트랜잭션 안에서 부른다
    // 재고 KPI의 DB 조회 (S1 상단 KPI, 대시보드 재고 KPI 공용)
    // 재고 행과 최근 7일 조정 건수를 REPEATABLE_READ 읽기 트랜잭션 하나로 읽는다 -> 같은 시점 기준
    // warehouseCodes: 빈 목록이면 전사, 아니면 지점 창고 1개
    private SummarySnapshot readSummarySnapshot(List<String> warehouseCodes) {
        // 범위는 "전체" 또는 "지점 창고 1개"뿐이다 -> 전체면 null(창고 조건 없음)
        String warehouseCode = warehouseCodes.isEmpty() ? null : warehouseCodes.getFirst();

        return readOnly(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
            // 1. 재고 행: 이 첫 쿼리에서 트랜잭션이 볼 DB 시점(스냅샷)이 정해진다
            List<Stock> stocks = findStocks(warehouseCodes);

            // 2. 최근 7일 기간: 스냅샷이 정해진 "뒤에" 기준 시각(now)을 구한다
            //      트랜잭션 전에 now를 구하면, now와 첫 쿼리 사이에 커밋된 조정은 재고 행에는 반영되지만
            //      이력 시각이 now보다 늦어 건수에서 빠진다 (부족 건수는 줄었는데 조정 건수는 그대로)
            //      스냅샷 뒤에 구하면 스냅샷에 보이는 조정은 모두 now 이전에 기록된 것이라 빠지지 않는다
            //      시작 = now의 한국 날짜에서 6일 전 0시 (오늘 포함 7일), 끝 = now (미래 시각의 이력은 세지 않는다)
            Instant now = Instant.now();
            Instant from = now.atZone(TimeZones.KST).toLocalDate()
                    .minusDays(RECENT_ADJUSTMENT_DAYS - 1)
                    .atStartOfDay(TimeZones.KST)
                    .toInstant();
            long recentAdjustmentCount = stockMovementRepository.countBetween(
                    MovementType.ADJUST, INITIAL_STOCK_REFERENCE_NO, from, now, warehouseCode);
            return new SummarySnapshot(stocks, recentAdjustmentCount);
        });
    }

    private List<Stock> findStocks(List<String> warehouseCodes) {
        return warehouseCodes.isEmpty()
                ? stockRepository.findAll()
                : stockRepository.findAllByWarehouseCodeIn(warehouseCodes);
    }

    // 그 상태인 재고 행의 품번 수 (같은 품번이 여러 창고에서 그 상태여도 1개). 대시보드용
    private static long countSkusByStatus(List<Stock> stocks, StockStatus status) {
        return stocks.stream()
                .filter(stock -> stock.getStatus() == status)
                .map(Stock::getSku)
                .distinct()
                .count();
    }

    private static long countByStatus(List<Stock> stocks, StockStatus status) {
        return stocks.stream().filter(stock -> stock.getStatus() == status).count();
    }

    // 격리 수준을 정한 읽기 전용 트랜잭션 안에서 work를 실행하고 결과를 돌려준다 (트랜잭션이 끝나면 커넥션을 바로 반납)
    // 이 클래스의 조회는 모두 여러 쿼리를 같은 시점으로 읽어야 해서 REPEATABLE_READ로 부른다
    // @Transactional을 붙인 private 메서드로는 안 된다: 같은 클래스 안의 호출은 프록시를 거치지 않아 트랜잭션이 열리지 않는다.
    private <T> T readOnly(int isolationLevel, Supplier<T> work) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        template.setIsolationLevel(isolationLevel);
        return template.execute(status -> work.get());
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

    // 부품 상세에 필요한 DB 조회 결과 (한 트랜잭션에서 같은 시점으로 읽은 값)
    private record StockRowSnapshot(Stock stock, String warehouseName, Instant lastAdjustedAt) {
    }

    private record DetailSnapshot(List<Stock> stocks, List<StockMovement> movements,
                                  Map<String, String> warehouseNameByCode) {
    }

    // KPI에 필요한 DB 조회 결과
    private record SummarySnapshot(List<Stock> stocks, long recentAdjustmentCount) {
    }

    // 재고 목록에 필요한 DB 조회 결과 (한 트랜잭션에서 읽은 값을 묶어서 밖으로 꺼낸다)
    private record StockSnapshot(List<Stock> stocks,
                                 Map<String, String> warehouseNameByCode,
                                 Map<StockKey, Instant> lastAdjustedAtByKey) {
    }
}