package erp.inventory.stock.application.dto.stock;

import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/*
 * S3. 부품 상세 (재고 조회 화면의 행 클릭 우측 패널)
 * 상단: 부품 정보 / 중단: 창고별 재고 / 하단: 최근 이동 5건
 * 창고와 이동 이력은 조회 범위(HQ 전사, 지점 자기 창고) 안의 것만 담는다.
 */
public record ItemStockResponse(
        String sku,
        String itemName,                       // 부품명 (Item). Item에 없는 sku면 null
        String category,                       // 분류 (Item). Item에 없는 sku면 null
        boolean active,                        // 활성 부품인가. false면 화면은 비활성 배지 + "재고 조정" 비활성 (Item에 없어도 false)
        long totalCurrentStock,                // 범위 안 창고들의 현재고 합계
        long totalAvailableStock,              // 범위 안 창고들의 가용 재고 합계
        List<WarehouseStock> warehouses,       // 창고별 재고 (창고 코드 순)
        List<RecentMovement> recentMovements   // 최근 이동 5건 (최신순)
) {

    // 창고 한 곳의 재고
    public record WarehouseStock(
            String warehouseCode,
            String warehouseName,
            int currentStock,
            int reservedStock,
            int availableStock,
            int safetyStock,       // 0 = 미설정 (화면은 "-")
            StockStatus status
    ) {
    }

    // 이동 이력 한 건
    public record RecentMovement(
            OffsetDateTime createdAt,      // 일시 (한국 시간)
            String warehouseCode,          // HQ는 여러 창고의 이력이 섞이므로 어느 창고인지 함께 보여준다
            MovementType movementType,     // 구분 (INBOUND, OUTBOUND, ADJUST ...)
            int quantityChange,            // 수량 (+ 증가, - 감소)
            String referenceNo,            // 처리 번호 (발주 번호, 주문 번호 등)
            String performedBy,            // 담당자 사번 (시스템 처리는 SYSTEM)
            String performedByName         // 담당자 이름 (이동 시점 이름. 시스템 처리는 "시스템", 모르면 null)
    ) {
    }

    // item: Item 서비스의 부품 정보 (없으면 null)
    public static ItemStockResponse of(String sku, ItemInfo item, List<Stock> stocks,
                                       Map<String, String> warehouseNameByCode, List<StockMovement> movements) {
        List<WarehouseStock> warehouses = stocks.stream()
                .map(stock -> new WarehouseStock(
                        stock.getWarehouseCode(),
                        warehouseNameByCode.get(stock.getWarehouseCode()),
                        stock.getCurrentStock(),
                        stock.getReservedStock(),
                        stock.getAvailableStock(),
                        stock.getSafetyStock(),
                        stock.getStatus()))
                .toList();
        List<RecentMovement> recentMovements = movements.stream()
                .map(movement -> new RecentMovement(
                        movement.getCreatedAt().atZone(TimeZones.KST).toOffsetDateTime(),
                        movement.getWarehouseCode(),
                        movement.getMovementType(),
                        movement.getQuantityChange(),
                        movement.getReferenceNo(),
                        movement.getPerformedBy(),
                        movement.getPerformedByName()))
                .toList();
        // mapToLong: int 합계가 넘치지 않도록 long으로 더한다
        long totalCurrentStock = stocks.stream().mapToLong(Stock::getCurrentStock).sum();
        long totalAvailableStock = stocks.stream().mapToLong(Stock::getAvailableStock).sum();

        return new ItemStockResponse(
                sku,
                (item == null) ? null : item.name(),
                (item == null) ? null : item.category(),
                item != null && item.active(),
                totalCurrentStock,
                totalAvailableStock,
                warehouses,
                recentMovements);
    }
}