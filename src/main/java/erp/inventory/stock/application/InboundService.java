package erp.inventory.stock.application;


import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.InboundItemRequest;
import erp.inventory.stock.application.dto.InboundRequest;
import erp.inventory.stock.application.dto.InboundResponse;
import erp.inventory.stock.domain.*;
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
 * 입고 반영 서비스 (API I1, Procurement -> Inventory).
 *
 * 락 순서 (모든 입고가 같은 순서로 잡는다 -> 데드락 없음)
 *   1. 입고 번호 (inbound_receipts 행)
 *   2. 창고 (공유 락)
 *   3. 재고 행 (sku 오름차순)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InboundService {

    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final InboundReceiptRepository inboundReceiptRepository;
    private final WarehouseRepository warehouseRepository;

    // I1. 입고 반영: 부품별 현재고 증가 + INBOUND 이력 기록 (전부 반영 또는 전부 실패)
    @Transactional
    public InboundResult receive(InboundRequest request) {
        // 1. 이미 처리된 입고 번호면 재고는 건드리지 않고 기존 결과를 돌려준다 (멱등성, 200)
        //    락을 잡기 전에 확인하는 "빠른 길": 대부분의 재시도는 여기서 끝난다.
//        List<StockMovement> processed = findInboundMovements(request.referenceNo());
//        if (!processed.isEmpty()) {
//            return new InboundResult(false, InboundResponse.from(processed));
//        }

        // 1. sku별 수량 정리 + 같은 sku 중복 검사
        //    TreeMap은 key(sku) 오름차순으로 정렬된다 -> 아래에서 항상 같은 순서로 처리(데드락 방지)
        Map<String, Integer> quantityBySku = new TreeMap<>();
        for (InboundItemRequest item : request.items()) {
            // put()은 같은 key가 이미 있으면 이전 값을 돌려준다 -> null이 아니면 중복
            if (quantityBySku.put(item.sku(), item.quantity()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        // 2. 입고 번호 선점 (멱등성): 처리 기록 행을 INSERT
        //    - 0행: 이미 처리된 번호
        //        같은 내용의 재요청 -> 재고는 건드리지 않고 기존 결과 (200)
        //        다른 내용(창고, 부품, 수량) -> 409 REFERENCE_NO_CONFLICT (200이면 호출자가 새 내용대로 입고됐다고 오해할 수 있다)
        //    - 같은 번호의 요청이 처리 중이면 여기서 기다렸다가, 그 요청이 커밋하면 0행이 된다.
        //    아래 단계에서 예외가 나면 롤백되어 이 행도 사라진다 -> 같은 번호로 다시 시도할 수 있다.
        if (inboundReceiptRepository.insertIfAbsent(request.referenceNo()) == 0) {
            List<StockMovement> received = findInboundMovements(request.referenceNo());
            if (!isSameInbound(received, request.warehouseCode(), quantityBySku)) {
                throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
            }
            return new InboundResult(false, InboundResponse.from(received));
        }

        // 3. 입고 창고 검사 + 공유 락: 존재하는 활성 본사 창고만 (본문의 참조값 오류이므로 400)
        //    입고가 끝날 때까지 창고 비활성화(FOR UPDATE)는 기다린다.
        validateInboundWarehouse(request.warehouseCode());

        // 4. 재고 증가 + 입고 이력 저장 (I6과 같은 코드 -> increaseStocks)
        List<StockMovement> movements = increaseStocks(
                request.warehouseCode(), quantityBySku, request.referenceNo(), request.performedBy());

        // 5. 처음 반영했으므로 201
        return new InboundResult(true, InboundResponse.from(movements));
    }

    // 재고 증가 + 입고 이력 저장 (I1, I6 공통). quantityBySku: sku 순(TreeMap), 수량 > 0
    // 반환: 저장한 입고 이력 (sku 순)
    private List<StockMovement> increaseStocks(String warehouseCode, Map<String, Integer> quantityBySku,
                                               String referenceNo, String performedBy) {
        if (quantityBySku.isEmpty()) {
            return List.of();  // 늘릴 부품이 없음 (I6에서 모든 부품을 0개 받은 경우)
        }

        // 재고 행 보장: 처음 입고되는 부품은 행이 없어서 잠글 수 없으므로 먼저 만든다 (sku 순)
        for (String sku : quantityBySku.keySet()) {
            stockRepository.insertIfAbsent(warehouseCode, sku);
        }

        // 재고 행 비관적 락 (sku 순, SELECT ... FOR UPDATE) -> 갱신 손실, 데드락 방지
        List<Stock> stocks = stockRepository.findAllForUpdate(warehouseCode, quantityBySku.keySet());

        // 재고 증가 + 입고 이력 (재고는 변경 감지로 커밋 시 UPDATE)
        List<StockMovement> movements = new ArrayList<>();
        for (Stock stock : stocks) {
            int quantity = quantityBySku.get(stock.getSku());
            stock.increase(quantity);
            movements.add(StockMovement.inbound(warehouseCode, stock.getSku(), quantity, referenceNo, performedBy));
        }
        stockMovementRepository.saveAll(movements);
        return movements;
    }

    // 같은 입고 번호로 저장된 입고 이력 (sku 순)
    private List<StockMovement> findInboundMovements(String referenceNo) {
        return stockMovementRepository.findAllByReferenceNoAndMovementTypeOrderBySkuAsc(
                referenceNo, MovementType.INBOUND);
    }

    // 이미 처리된 입고와 요청 내용(창고, sku별 수량)이 같은가
    // performedBy는 비교하지 않는다: 처리자가 달라도 같은 입고의 재시도로 본다
    private boolean isSameInbound(List<StockMovement> received, String warehouseCode, Map<String, Integer> quantityBySku) {
        Map<String, Integer> receivedQuantityBySku = new TreeMap<>();
        for (StockMovement movement : received) {
            if (!movement.getWarehouseCode().equals(warehouseCode)) {
                return false;
            }
            receivedQuantityBySku.put(movement.getSku(), movement.getQuantityChange());  // 입고 이력은 양수
        }
        return receivedQuantityBySku.equals(quantityBySku);
    }

    // 입고 창고: 없는 코드, 지점 창고, 비활성 창고 -> 400 INVALID_INBOUND_WAREHOUSE
    // 공유 락(FOR SHARE)으로 조회: 확인한 "활성" 상태가 입고가 끝날 때까지 바뀌지 않게 한다.
    private void validateInboundWarehouse(String warehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INBOUND_WAREHOUSE));
        if (warehouse.getType() != WarehouseType.HQ || !warehouse.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_INBOUND_WAREHOUSE);
        }
    }
}
