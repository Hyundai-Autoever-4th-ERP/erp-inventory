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

        // 2. sku별 수량 정리 + 같은 sku 중복 검사
        //    TreeMap은 key(sku) 오름차순으로 정렬된다 -> 아래에서 항상 같은 순서로 처리(데드락 방지)
        Map<String, Integer> quantityBySku = new TreeMap<>();
        for (InboundItemRequest item : request.items()) {
            // put()은 같은 key가 이미 있으면 이전 값을 돌려준다 -> null이 아니면 중복
            if (quantityBySku.put(item.sku(), item.quantity()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        // 2. 입고 번호 선점 (멱등성): 처리 기록 행을 INSERT
        //    - 0행: 이미 처리된 번호 -> 재고는 건드리지 않고 기존 결과를 돌려준다 (200)
        //    - 같은 번호의 요청이 처리 중이면 여기서 기다렸다가, 그 요청이 커밋하면 0행이 된다.
        //    sku가 달라도 번호가 같으면 여기서 막히므로, 한 번호는 한 요청만 반영된다.
        //    아래 단계에서 예외가 나면 롤백되어 이 행도 사라진다 -> 같은 번호로 다시 시도할 수 있다.
        if (inboundReceiptRepository.insertIfAbsent(request.referenceNo()) == 0) {
            return new InboundResult(false, InboundResponse.from(findInboundMovements(request.referenceNo())));
        }

        // 3. 입고 창고 검사 + 공유 락: 존재하는 활성 본사 창고만 (본문의 참조값 오류이므로 400)
        //    입고가 끝날 때까지 창고 비활성화(FOR UPDATE)는 기다린다.
        validateInboundWarehouse(request.warehouseCode());

        // 4. 재고 행 보장: 처음 입고되는 부품은 행이 없어서 잠글 수 없으므로 먼저 만든다 (sku 순)
        for (String sku : quantityBySku.keySet()) {
            stockRepository.insertIfAbsent(request.warehouseCode(), sku);
        }

        // 5. 재고 행 비관적 락 (sku 순, SELECT ... FOR UPDATE)
        //    같은 재고에 동시에 들어온 다른 입고는 이 트랜잭션이 끝날 때까지 기다린다 -> 갱신 손실 방지
        List<Stock> stocks = stockRepository.findAllForUpdate(request.warehouseCode(), quantityBySku.keySet());

        // 6. 락을 잡은 뒤 한 번 더 확인 (같은 입고 번호의 요청이 "동시에" 들어온 경우)
        //    먼저 들어온 요청이 커밋해야 락이 풀리므로, 여기서는 그 결과(이력)가 보인다.
//        processed = findInboundMovements(request.referenceNo());
//        if (!processed.isEmpty()) {
//            return new InboundResult(false, InboundResponse.from(processed));
//        }

        // 7. 재고 증가 + 입고 이력 생성 (stocks가 sku 순이므로 이력과 응답도 sku 순)
        //    재고는 변경 감지(dirty checking)로 커밋 시 UPDATE된다.
        List<StockMovement> movements = new ArrayList<>();
        for (Stock stock : stocks) {
            int quantity = quantityBySku.get(stock.getSku());
            stock.increase(quantity);
            movements.add(StockMovement.inbound(
                    request.warehouseCode(), stock.getSku(), quantity,
                    request.referenceNo(), request.performedBy()));
        }
        stockMovementRepository.saveAll(movements);

        // 8. 처음 반영했으므로 201
        return new InboundResult(true, InboundResponse.from(movements));
    }

    // 같은 입고 번호로 저장된 입고 이력 (sku 순)
    private List<StockMovement> findInboundMovements(String referenceNo) {
        return stockMovementRepository.findAllByReferenceNoAndMovementTypeOrderBySkuAsc(
                referenceNo, MovementType.INBOUND);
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
