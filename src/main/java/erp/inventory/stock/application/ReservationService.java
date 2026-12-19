package erp.inventory.stock.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.stock.application.dto.reservation.ReservationConfirmRequest;
import erp.inventory.stock.application.dto.reservation.ReservationItemRequest;
import erp.inventory.stock.application.dto.reservation.ReservationRequest;
import erp.inventory.stock.application.dto.reservation.ReservationResponse;
import erp.inventory.stock.application.dto.reservation.ReservationResult;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.stock.domain.receipt.OutboundReceiptRepository;
import erp.inventory.stock.domain.reservation.Reservation;
import erp.inventory.stock.domain.reservation.ReservationRepository;
import erp.inventory.stock.domain.reservation.ReservationStatus;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;

/*
 * 재고 예약 서비스 (API I3, I4, I5, Sales -> Inventory).
 *   I3 예약: 판매 주문 승인 시 가용 재고를 잡아 둔다 (reserved_stock +)
 *   I4 확정: 본사 출고(SHIPPED) 시 출고 반영 (current_stock -, reserved_stock -, OUTBOUND 이력). 지점 도착은 I6
 *   I5 해제: 주문 취소 시 잡아 둔 재고를 놓는다 (reserved_stock -)
 *
 * 락 순서 (입고/출고와 같이 "번호 -> 재고 행(sku 순)"을 지킨다 -> 데드락 없음)
 *   I3: 예약 번호 선점(INSERT) -> 창고(공유 락) -> 재고 행
 *   I4: 예약 행(FOR UPDATE) -> 출고 번호 선점(INSERT) -> 재고 행
 *   I5: 예약 행(FOR UPDATE) -> 재고 행
 *
 * 창고 정책
 *   새 예약(I3)은 활성 본사 창고만 받는다 (즉시 출고와 같은 규칙).
 *   확정(I4)과 해제(I5)는 창고 활성 여부를 보지 않는다. 비활성화 전에 승인된 주문은 끝까지 처리해야 하기 때문이다.
 *   - 확정은 본사가 이미 물건을 내보낸 뒤 호출된다. 막으면 물건은 나갔는데 현재고에는 남아 장부가 틀어진다.
 *   - 해제는 잡아 둔 재고를 놓는 것이라 언제든 가능해야 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReservationService {

    private final ReservationRepository reservationRepository;
    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final OutboundReceiptRepository outboundReceiptRepository;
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

    // I4. 예약 확정: 예약한 수량만큼 출고 (현재고 -, 예약 재고 -, OUTBOUND 이력). 이미 확정이면 현재 상태(200)
    @Transactional
    // 창고 활성 여부는 보지 않는다 (클래스 주석의 창고 정책 참고)
    public ReservationResponse confirm(Long reservationId, ReservationConfirmRequest request) {
        // 1. 예약 행 락 + 상태 확인
        Reservation reservation = getForUpdate(reservationId);
        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            return ReservationResponse.from(reservation);   // 재요청: 다시 출고하지 않는다
        }
        if (reservation.getStatus() == ReservationStatus.CANCELED) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_STATUS);
        }

        // 2. 출고 번호 선점: 같은 번호가 즉시 출고(I2)로 이미 쓰였으면 409 (한 번호는 한 번만 출고)
        if (outboundReceiptRepository.insertIfAbsent(reservation.getReferenceNo()) == 0) {
            throw new BusinessException(ErrorCode.REFERENCE_NO_CONFLICT);
        }

        // 일부 품목만 반영되면 출고 번호 선점과 차감을 모두 롤백한다.
        Map<String, Integer> quantityBySku = reservation.quantityBySku();
        // 일괄 갱신 후 영속성 컨텍스트가 초기화되므로 예약 상태도 같은 트랜잭션에서 먼저 반영한다.
        reservation.confirm();
        int updated = stockRepository.deductReservedStock(reservationId, reservation.getWarehouseCode());
        if (quantityBySku.isEmpty() || updated != quantityBySku.size()) {
            throw new IllegalStateException("예약 품목과 출고 가능한 재고가 일치하지 않습니다.");
        }
        List<StockMovement> movements = new ArrayList<>();
        for (Map.Entry<String, Integer> item : quantityBySku.entrySet()) {
            movements.add(StockMovement.outbound(
                    reservation.getWarehouseCode(), item.getKey(), item.getValue(),
                    reservation.getReferenceNo(), request.performedBy(), request.performedByName()));
        }
        stockMovementRepository.saveAll(movements);

        return ReservationResponse.from(reservation);
    }

    // I5. 예약 해제: 예약 재고만 감소 (현재고, 이력은 그대로). 이미 해제면 현재 상태(200)
    @Transactional
    public ReservationResponse cancel(Long reservationId) {
        // 1. 예약 행 락 + 상태 확인
        Reservation reservation = getForUpdate(reservationId);
        if (reservation.getStatus() == ReservationStatus.CANCELED) {
            return ReservationResponse.from(reservation);
        }
        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            throw new BusinessException(ErrorCode.INVALID_RESERVATION_STATUS);
        }

        // 2. 재고 행 락 (sku 순) -> 예약 재고 감소
        Map<String, Integer> quantityBySku = reservation.quantityBySku();
        for (Stock stock : lockReservedStocks(reservation.getWarehouseCode(), quantityBySku)) {
            stock.releaseReservation(quantityBySku.get(stock.getSku()));
        }

        // 3. 상태 변경 (RESERVED -> CANCELED)
        reservation.cancel();
        return ReservationResponse.from(reservation);
    }

    // 방금 선점했거나(처음 예약) 이미 있는(재요청) 예약을 읽는다. 없으면 코드 버그이므로 500
    private Reservation getByReferenceNo(String referenceNo) {
        return reservationRepository.findByReferenceNo(referenceNo)
                .orElseThrow(() -> new IllegalStateException("선점한 예약을 찾을 수 없습니다: " + referenceNo));
    }

    // 확정/해제할 예약을 잠그고 읽는다. 없으면 404
    private Reservation getForUpdate(Long reservationId) {
        return reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESERVATION_NOT_FOUND));
    }

    // 예약한 부품의 재고 행 락. 예약할 때 행이 있었고 재고 행은 지우지 않으므로 반드시 모두 있어야 한다.
    private List<Stock> lockReservedStocks(String warehouseCode, Map<String, Integer> quantityBySku) {
        List<Stock> stocks = stockRepository.findAllForUpdate(warehouseCode, quantityBySku.keySet());
        if (stocks.size() != quantityBySku.size()) {
            throw new IllegalStateException("예약한 부품의 재고 행이 없습니다: " + quantityBySku.keySet());
        }
        return stocks;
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
