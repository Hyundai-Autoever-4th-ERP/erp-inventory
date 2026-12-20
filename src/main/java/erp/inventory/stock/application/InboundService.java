package erp.inventory.stock.application;


import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.inbound.BranchInboundItemRequest;
import erp.inventory.stock.application.dto.inbound.BranchInboundRequest;
import erp.inventory.stock.application.dto.inbound.BranchInboundResponse;
import erp.inventory.stock.application.dto.inbound.BranchInboundResult;
import erp.inventory.stock.application.dto.inbound.InboundItemRequest;
import erp.inventory.stock.application.dto.inbound.InboundRequest;
import erp.inventory.stock.application.dto.inbound.InboundResponse;
import erp.inventory.stock.application.dto.inbound.InboundResult;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.stock.domain.receipt.InboundReceipt;
import erp.inventory.stock.domain.receipt.InboundReceiptRepository;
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
 * 입고 반영 서비스.
 *   I1 본사 입고 (Procurement -> Inventory): 구매 물품이 본사 창고에 들어옴
 *   I6 지점 입고 (Sales -> Inventory): 본사에서 출고(I2, I4)한 판매 주문 물품이 지점에 도착함
 *
 *   두 API 모두 inbound_receipts로 번호를 선점한다 -> 한 번호는 I1이든 I6이든 한 번만 입고된다.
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

        // 2. 입고 번호 선점 (멱등성): 처리 기록 행을 INSERT (입고 창고도 함께 기록)
        //    - 0행: 이미 처리된 번호
        //        같은 내용의 재요청 -> 재고는 건드리지 않고 기존 결과 (200)
        //        다른 내용(창고, 부품, 수량) -> 409 REFERENCE_NO_CONFLICT (200이면 호출자가 새 내용대로 입고됐다고 오해할 수 있다)
        //    - 같은 번호의 요청이 처리 중이면 여기서 기다렸다가, 그 요청이 커밋하면 0행이 된다.
        //    아래 단계에서 예외가 나면 롤백되어 이 행도 사라진다 -> 같은 번호로 다시 시도할 수 있다.
        if (inboundReceiptRepository.insertIfAbsent(request.referenceNo(), request.warehouseCode()) == 0) {
            List<StockMovement> received = findInboundMovements(request.referenceNo());
            if (!isSameInbound(request.referenceNo(), request.warehouseCode(), received, quantityBySku)) {
                throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
            }
            return new InboundResult(false, InboundResponse.from(received));
        }

        // 3. 입고 창고 검사 + 공유 락: 존재하는 활성 본사 창고만 (본문의 참조값 오류이므로 400)
        //    입고가 끝날 때까지 창고 비활성화(FOR UPDATE)는 기다린다.
        validateInboundWarehouse(request.warehouseCode());

        // 4. 재고 증가 + 입고 이력 저장 (I6과 같은 코드 -> increaseStocks)
        List<StockMovement> movements = increaseStocks(
                request.warehouseCode(), quantityBySku, request.referenceNo(),
                request.performedBy(), request.performedByName());

        // 5. 처음 반영했으므로 201
        return new InboundResult(true, InboundResponse.from(movements));
    }

    // I6. 지점 입고 반영: 출고(I2 또는 I4)된 판매 주문 물품이 지점에 도착하면 실수령량만큼 지점 현재고 증가 + INBOUND 이력
    //     출고 번호(판매 주문 번호)를 입고 번호로도 쓴다. 출고량과 실수령량의 차이는 재고에 반영하지 않는다(본사 출고는 이미 반영됨).
    @Transactional
    public BranchInboundResult receiveAtBranch(String referenceNo, BranchInboundRequest request) {
        // 1. sku별 실수령량 정리 + 같은 sku 중복 검사 (sku 순)
        Map<String, Integer> receivedBySku = new TreeMap<>();
        for (BranchInboundItemRequest item : request.items()) {
            if (receivedBySku.put(item.sku(), item.receivedQuantity()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
        // 실제로 늘릴 부품만 남긴다: 0개 받은 부품은 재고도 이력도 바뀌지 않는다 (이력은 변화량 0을 저장하지 않는다)
        Map<String, Integer> increaseBySku = new TreeMap<>(receivedBySku);
        increaseBySku.values().removeIf(quantity -> quantity == 0);

        // 2. 입고 번호 선점 + 받는 창고 기록 (I1과 같은 방식). 재요청인지는 5단계에서 처리한다
        boolean firstRequest = inboundReceiptRepository.insertIfAbsent(
                referenceNo, request.receivingWarehouseCode()) == 1;

        // 3. 출고 기록: 이 번호로 출고된 적이 없으면 404 (URL이 가리키는 출고가 없음)
        List<StockMovement> outbounds = findOutboundMovements(referenceNo);
        if (outbounds.isEmpty()) {
            throw new BusinessException(ErrorCode.OUTBOUND_NOT_FOUND);
        }

        // 4. 품목 검사 (처음이든 재요청이든): 출고된 부품과 정확히 같고, 부품마다 실수령량 <= 출고량
        //    재요청도 검사해야 "0개로 명시한 부품"과 "빠뜨린 부품"이 구분된다.
        //    (품목이 출고와 같다는 것이 확인되면, 이력이 없는 부품 = 0개 받은 부품이 된다)
        validateReceivedItems(outbounds, receivedBySku);

        // 5. 이미 처리된 번호: 받은 창고(처리 기록)와 실수령량(이력)이 같으면 200, 다르면 409
        //    받는 창고의 상태는 다시 검사하지 않는다: 처음 반영 뒤 창고가 비활성화돼도 재시도는 200이어야 한다
        if (!firstRequest) {
            List<StockMovement> received = findInboundMovements(referenceNo);
            if (!isSameInbound(referenceNo, request.receivingWarehouseCode(), received, increaseBySku)) {
                throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
            }
            return new BranchInboundResult(false, BranchInboundResponse.of(
                    referenceNo, request.receivingWarehouseCode(), outbounds, received));
        }

        // 6. 받는 창고 검사 + 공유 락 (출고 이력은 한 창고에서만 나가므로 첫 이력의 창고가 출고 창고)
        validateReceivingWarehouse(request.receivingWarehouseCode(), outbounds.getFirst().getWarehouseCode());

        // 7. 지점 재고 증가 + 입고 이력 저장 (I1과 같은 코드)
        List<StockMovement> movements = increaseStocks(
                request.receivingWarehouseCode(), increaseBySku, referenceNo,
                request.performedBy(), request.performedByName());

        // 8. 처음 반영했으므로 201
        return new BranchInboundResult(true, BranchInboundResponse.of(
                referenceNo, request.receivingWarehouseCode(), outbounds, movements));
    }

    // 재고 증가 + 입고 이력 저장 (I1, I6 공통). quantityBySku: sku 순(TreeMap), 수량 > 0
    // 반환: 저장한 입고 이력 (sku 순)
    private List<StockMovement> increaseStocks(String warehouseCode, Map<String, Integer> quantityBySku,
                                               String referenceNo, String performedBy, String performedByName) {
        if (quantityBySku.isEmpty()) {
            return List.of();  // 늘릴 부품이 없음 (I6에서 모든 부품을 0개 받은 경우)
        }

        List<StockMovement> movements = new ArrayList<>(quantityBySku.size());
        for (Map.Entry<String, Integer> entry : quantityBySku.entrySet()) {
            String sku = entry.getKey();
            int quantity = entry.getValue();
            if (quantity <= 0) {
                throw new IllegalArgumentException("입고 수량은 1 이상이어야 합니다: " + quantity);
            }
            movements.add(StockMovement.inbound(
                    warehouseCode, sku, quantity, referenceNo, performedBy, performedByName));
        }
        // 같은 TreeMap 순서로 품목과 수량을 짝지어 한 번에 반영한다.
        int updated = stockRepository.addInboundWithHistory(warehouseCode,
                quantityBySku.keySet().toArray(String[]::new), quantityBySku.values().toArray(Integer[]::new),
                referenceNo, performedBy, movements.getFirst().getPerformedByName());
        if (updated != quantityBySku.size()) {
            throw new IllegalStateException("재고 반영 건수가 입고 품목 수와 일치하지 않습니다.");
        }
        return movements;
    }

    // 같은 입고 번호로 저장된 입고 이력 (sku 순)
    private List<StockMovement> findInboundMovements(String referenceNo) {
        return stockMovementRepository.findAllByReferenceNoAndMovementTypeOrderBySkuAsc(
                referenceNo, MovementType.INBOUND);
    }

    // 이미 처리된 입고와 요청 내용이 같은가 (I1, I6 공통)
    //   창고: 처리 기록(inbound_receipts)의 창고와 비교. 모든 품목을 0개 받으면 이력이 없어서 이력으로는 비교할 수 없다.
    //         기록된 창고가 없는 번호(컬럼 추가 전 번호, 배포 전환 중 구버전이 처리한 번호)는 입고 이력의 창고로 비교한다.
    //         이력도 없으면 창고를 알 수 없으므로 다른 것으로 본다 -> 409
    //   수량: 입고 이력의 sku별 수량과 비교. quantityBySku는 0개 품목을 뺀 것 (이력에도 0개 품목은 없다)
    // performedBy, performedByName은 비교하지 않는다: 처리자가 달라도 같은 입고의 재시도로 본다
    private boolean isSameInbound(String referenceNo, String warehouseCode,
                                  List<StockMovement> received, Map<String, Integer> quantityBySku) {
        String receivedWarehouseCode = inboundReceiptRepository.findById(referenceNo)
                .map(InboundReceipt::getWarehouseCode)
                .orElse(null);

        // 한 번호의 입고 이력은 모두 한 창고에 저장되므로 첫 이력의 창고가 받은 창고다
        if (receivedWarehouseCode == null && !received.isEmpty()) {
            receivedWarehouseCode = received.getFirst().getWarehouseCode();
        }

        if (!warehouseCode.equals(receivedWarehouseCode)) {
            return false;
        }
        Map<String, Integer> receivedQuantityBySku = new TreeMap<>();
        for (StockMovement movement : received) {
            receivedQuantityBySku.put(movement.getSku(), movement.getQuantityChange());  // 입고 이력은 양수
        }
        return receivedQuantityBySku.equals(quantityBySku);
    }

    // 같은 출고 번호로 저장된 출고 이력 (sku 순). 변화량은 음수
    private List<StockMovement> findOutboundMovements(String referenceNo) {
        return stockMovementRepository.findAllByReferenceNoAndMovementTypeOrderBySkuAsc(
                referenceNo, MovementType.OUTBOUND);
    }

    // 받는 창고: 없는 코드, 본사 창고, 비활성 지점, 출고 창고에서 공급받지 않는 지점 -> 400 INVALID_RECEIVING_WAREHOUSE
    // 공유 락(FOR SHARE): 입고가 끝날 때까지 창고 비활성화, 공급 창고 변경(FOR UPDATE)은 기다린다.
    private void validateReceivingWarehouse(String warehouseCode, String outboundWarehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_RECEIVING_WAREHOUSE));
        if (warehouse.getType() != WarehouseType.BRANCH || !warehouse.isActive()
                || !outboundWarehouseCode.equals(warehouse.getSupplyWarehouseCode())) {
            throw new BusinessException(ErrorCode.INVALID_RECEIVING_WAREHOUSE);
        }
    }

    // 수령 품목: 출고된 부품과 정확히 같아야 하고(빠진 부품, 없던 부품 X), 부품마다 실수령량 <= 출고량
    //   -> 400 INVALID_RECEIVED_ITEMS
    private void validateReceivedItems(List<StockMovement> outbounds, Map<String, Integer> receivedBySku) {
        Map<String, Integer> shippedBySku = new TreeMap<>();
        for (StockMovement outbound : outbounds) {
            shippedBySku.put(outbound.getSku(), -outbound.getQuantityChange());  // 출고 이력은 음수 -> 출고량
        }
        if (!shippedBySku.keySet().equals(receivedBySku.keySet())) {
            throw new BusinessException(ErrorCode.INVALID_RECEIVED_ITEMS);
        }
        for (Map.Entry<String, Integer> received : receivedBySku.entrySet()) {
            if (received.getValue() > shippedBySku.get(received.getKey())) {
                throw new BusinessException(ErrorCode.INVALID_RECEIVED_ITEMS);
            }
        }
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
