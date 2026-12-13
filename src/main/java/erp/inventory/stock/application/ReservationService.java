package erp.inventory.stock.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.ReservationItemRequest;
import erp.inventory.stock.application.dto.ReservationRequest;
import erp.inventory.stock.application.dto.ReservationResponse;
import erp.inventory.stock.domain.Reservation;
import erp.inventory.stock.domain.ReservationRepository;
import erp.inventory.stock.domain.Stock;
import erp.inventory.stock.domain.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/*
 * 재고 예약 서비스 (API I3, I4, I5, Sales -> Inventory).
 *   I3 예약: 판매 주문 승인 시 가용 재고를 잡아 둔다 (reserved_stock +)
 *   I4 확정: 지점 수령 시 출고 반영 (current_stock -, reserved_stock -, OUTBOUND 이력)
 *   I5 해제: 주문 취소 시 잡아 둔 재고를 놓는다 (reserved_stock -)
 *
 * 락 순서 (입고/출고와 같이 "번호 -> 재고 행(sku 순)"을 지킨다 -> 데드락 없음)
 *   I3: 예약 번호 선점(INSERT) -> 창고(공유 락) -> 재고 행
 *   I4: 예약 행(FOR UPDATE) -> 출고 번호 선점(INSERT) -> 재고 행
 *   I5: 예약 행(FOR UPDATE) -> 재고 행
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReservationService {

    private final ReservationRepository reservationRepository;
    private final StockRepository stockRepository;
    private final WarehouseRepository warehouseRepository;

    // I3. 재고 예약: 부품별 예약 재고 증가 (전부 예약 또는 전부 실패). 현재고와 이력은 바뀌지 않는다.
    @Transactional
    public ReservationResult reserve(ReservationRequest request) {
        // 1. sku별 수량 정리 + 같은 sku 중복 검사 (TreeMap: sku 오름차순)
        Map<String, Integer> quantityBySku = new TreeMap<>();
        for (ReservationItemRequest item : request.items()) {
            if (quantityBySku.put(item.sku(), item.quantity()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        // 2. 예약 번호 선점 (멱등성). 0행이면 이미 예약된 번호
        //    - 같은 내용(창고, sku별 수량) -> 현재 예약 상태를 그대로 돌려준다 (200)
        //    - 다른 내용 -> 409 REFERENCE_NO_CONFLICT
        //    아래 단계에서 실패하면 롤백되어 이 행도 사라진다 -> 같은 번호로 다시 시도할 수 있다.
        if (reservationRepository.insertIfAbsent(request.referenceNo(), request.warehouseCode(), request.performedBy()) == 0) {
            Reservation existing = getByReferenceNo(request.referenceNo());
            if (!existing.hasSameContent(request.warehouseCode(), quantityBySku)) {
                throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
            }
            return new ReservationResult(false, ReservationResponse.from(existing));
        }

        // 3. 예약 창고 검사 + 공유 락 (출고할 재고를 잡는 것이므로 출고 창고와 같은 규칙: 활성 본사 창고)
        validateWarehouse(request.warehouseCode());

        // 4. 재고 행 비관적 락 (sku 순). 출고와 같이 행을 새로 만들지 않는다: 재고 행 없음 = 가용 0
        List<Stock> stocks = stockRepository.findAllForUpdate(request.warehouseCode(), quantityBySku.keySet());
        if (stocks.size() != quantityBySku.size()) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);
        }

        // 5. 가용 재고 확인 (락을 잡은 뒤에 확인). 하나라도 부족하면 아무것도 예약하지 않는다.
        for (Stock stock : stocks) {
            if (stock.getAvailableStock() < quantityBySku.get(stock.getSku())) {
                throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK);
            }
        }

        // 6. 예약 재고 증가 + 예약 항목 기록 (예약 항목은 커밋 시 reservation_items에 INSERT된다)
        Reservation reservation = getByReferenceNo(request.referenceNo());
        for (Stock stock : stocks) {
            int quantity = quantityBySku.get(stock.getSku());
            stock.reserve(quantity);
            reservation.addItem(stock.getSku(), quantity);
        }

        // 7. 처음으로 예약했으므로 201
        return new ReservationResult(true, ReservationResponse.from(reservation));
    }

    // 방금 선점했거나(처음 예약) 이미 있는(재요청) 예약을 읽는다. 없으면 코드 버그이므로 500
    private Reservation getByReferenceNo(String referenceNo) {
        return reservationRepository.findByReferenceNo(referenceNo)
                .orElseThrow(() -> new IllegalStateException("선점한 예약을 찾을 수 없습니다: " + referenceNo));
    }

    // 예약 창고: 없는 코드, 지점 창고, 비활성 창고 -> 400 INVALID_OUTBOUND_WAREHOUSE
    private void validateWarehouse(String warehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_OUTBOUND_WAREHOUSE));
        if (warehouse.getType() != WarehouseType.HQ || !warehouse.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_OUTBOUND_WAREHOUSE);
        }
    }
}
