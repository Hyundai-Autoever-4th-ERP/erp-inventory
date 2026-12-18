package erp.inventory.stock.application;


import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.outbound.OutboundItemRequest;
import erp.inventory.stock.application.dto.outbound.OutboundRequest;
import erp.inventory.stock.application.dto.outbound.OutboundResponse;
import erp.inventory.stock.application.dto.outbound.OutboundResult;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.stock.domain.receipt.OutboundReceiptRepository;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/*
 * 즉시 출고 서비스 (API I2, Sales -> Inventory).
 * 예약 없이 한 번에 출고한다: 가용 재고 확인 -> 현재고 감소 -> OUTBOUND 이력 기록
 *
 * 락 순서는 입고(InboundService)와 같다 -> 입고와 출고가 같은 재고에 동시에 와도 데드락 없음
 *   1. 출고 번호 (outbound_receipts 행)
 *   2. 창고 (공유 락)
 *   3. 재고 행 (sku 오름차순)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OutboundService {

    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final OutboundReceiptRepository outboundReceiptRepository;
    private final WarehouseRepository warehouseRepository;

    // I2. 즉시 출고: 부품별 현재고 감소 + OUTBOUND 이력 기록 (전부 출고 또는 전부 실패)
    @Transactional
    public OutboundResult ship(OutboundRequest request) {
        // 1. sku별 수량 정리 + 같은 sku 중복 검사 (TreeMap: sku 오름차순)
        Map<String, Integer> quantityBySku = new TreeMap<>();
        for (OutboundItemRequest item : request.items()) {
            if (quantityBySku.put(item.sku(), item.quantity()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        // 2. 출고 번호 선점 (멱등성). 0행이면 이미 처리된 번호
        //    - 같은 내용의 재요청 -> 기존 결과 (200)
        //    - 다른 내용(창고, 부품, 수량) -> 409 REFERENCE_NO_CONFLICT (200이면 호출자가 새 내용대로 출고됐다고 오해할 수 있다)
        //    재고 부족(409) 등으로 실패하면 롤백되어 이 행도 사라진다 -> 재고가 채워진 뒤 같은 번호로 다시 시도할 수 있다.
        if (outboundReceiptRepository.insertIfAbsent(request.referenceNo()) == 0) {
            List<StockMovement> shipped = findOutboundMovements(request.referenceNo());
            if (!isSameOutbound(shipped, request.warehouseCode(), quantityBySku)) {
                throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
            }
            return new OutboundResult(false, OutboundResponse.from(shipped));
        }

        // 3. 출고 창고 검사 + 공유 락 (활설 본사 창고만, 출고 중 비활성화는 기다린다)
        validateOutboundWarehouse(request.warehouseCode());

        // 4. 재고 행 비관적 락 (sku 순)
        //    입고와 달리 행을 새로 만들지 않는다: 재고 행이 없다 = 가용 재고 0 = 출고 불가
        List<Stock> stocks = stockRepository.findAllForUpdate(request.warehouseCode(), quantityBySku.keySet());
        if (stocks.size() != quantityBySku.size()) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);  // 재고 행이 없는 부품이 있음
        }

        // 5. 가용 재고 확인 (락을 잡은 뒤에 확인해야 다른 출고와 동시에 통과하지 않는다)
        //    하나라도 부족하면 아무것도 출고하지 않는다 (전부 또는 전무)
        for (Stock stock : stocks) {
            if (stock.getAvailableStock() < quantityBySku.get(stock.getSku())) {
                throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);
            }
        }

        // 6. 현재고 감소 + 출고 이력 생성 (sku 순)
        List<StockMovement> movements = new ArrayList<>();
        for (Stock stock : stocks) {
            int quantity = quantityBySku.get(stock.getSku());
            stock.decrease(quantity);
            movements.add(StockMovement.outbound(
                    request.warehouseCode(), stock.getSku(), quantity,
                    request.referenceNo(), request.performedBy(), request.performedByName()));
        }
        stockMovementRepository.saveAll(movements);

        // 7. 처음 출고했으므로 201
        return new OutboundResult(true, OutboundResponse.from(movements));
    }

    // 같은 출고 번호로 저장된 출고 이력 (sku 순)
    private List<StockMovement> findOutboundMovements(String referenceNo) {
        return stockMovementRepository.findAllByReferenceNoAndMovementTypeOrderBySkuAsc(
                referenceNo, MovementType.OUTBOUND);
    }

    // 이미 처리된 출고와 요청 내용(창고, sku별 수량)이 같은가
    // performedBy, performedByName은 비교하지 않는다: 처리자가 달라도 같은 출고의 재시도로 본다
    private boolean isSameOutbound(List<StockMovement> shipped, String warehouseCode, Map<String, Integer> quantityBySku) {
        Map<String, Integer> shippedQuantityBySku = new TreeMap<>();
        for (StockMovement movement : shipped) {
            if (!movement.getWarehouseCode().equals(warehouseCode)) {
                return false;
            }
            shippedQuantityBySku.put(movement.getSku(), -movement.getQuantityChange());  // 이력은 음수로 저장됨
        }
        return shippedQuantityBySku.equals(quantityBySku);
    }

    // 출고 창고: 없는 코드, 지점 창고, 비활성 창고 -> 400 INVALID_OUTBOUND_WAREHOUSE
    private void validateOutboundWarehouse(String warehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_OUTBOUND_WAREHOUSE));
        if (warehouse.getType() != WarehouseType.HQ || !warehouse.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_OUTBOUND_WAREHOUSE);
        }
    }
}
