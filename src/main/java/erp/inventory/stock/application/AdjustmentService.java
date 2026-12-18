package erp.inventory.stock.application;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.global.time.TimeZones;
import erp.inventory.stock.application.dto.adjustment.AdjustmentRequest;
import erp.inventory.stock.application.dto.adjustment.AdjustmentResponse;
import erp.inventory.stock.application.dto.adjustment.AdjustmentResult;
import erp.inventory.stock.domain.adjustment.AdjustmentReceipt;
import erp.inventory.stock.domain.adjustment.AdjustmentReceiptRepository;
import erp.inventory.stock.domain.movement.MovementType;
import erp.inventory.stock.domain.movement.StockMovement;
import erp.inventory.stock.domain.movement.StockMovementRepository;
import erp.inventory.stock.domain.stock.Stock;
import erp.inventory.stock.domain.stock.StockRepository;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/*
 * 재고 직접 추가, 조정 서비스 (A1). 입출고 외의 보정: 입고 누락, 파손, 실사 보정, 반품 등.
 *
 * 트랜잭션: Item 확인(외부 호출)은 트랜잭션 밖에서 먼저 하고, DB 변경만 짧은 트랜잭션으로 묶는다.
 *   (재고 조회 리뷰에서 고친 것과 같은 이유: Item 응답을 기다리는 동안 DB 커넥션과 재고 행 락을 잡지 않는다)
 *   그래서 메서드에 @Transactional을 붙이지 않고 TransactionTemplate으로 범위를 정한다.
 *   TransactionTemplate은 스프링 부트가 기본으로 만들어 둔 빈(쓰기 가능)을 주입받는다.
 */
@Slf4j  // log 필드를 만들어 준다 (조정마다 한 줄 남겨 단시간 반복 조정을 추적)
@Service
@RequiredArgsConstructor
public class AdjustmentService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final ItemClient itemClient;
    private final WarehouseRepository warehouseRepository;
    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final TransactionTemplate transactionTemplate;
    private final AdjustmentReceiptRepository adjustmentReceiptRepository;

    // A1. 재고 직접 추가, 조정: 현재고 변경 + ADJUST 이력(조정 번호, 사유, 메모, 처리자)
    public AdjustmentResult adjust(AuthUser loginUser, AdjustmentRequest request) {
        // 0. 이미 처리된 요청 키인지 먼저 확인 (Item 호출 전, 읽기만)
        //    재요청은 처음 조정이 이미 끝난 요청이다. 그 사이 부품이 비활성화되거나 Item이 장애여도
        //    처음 결과를 200으로 돌려줘야 사용자가 조정 완료를 알 수 있다 (다른 내용이면 409)
        //    처리 기록이 없을 때만 아래로 내려가 Item을 검증한다
        AdjustmentResponse previous = transactionTemplate.execute(status -> findPreviousResult(request).orElse(null));
        if (previous != null) {
            return new AdjustmentResult(false, previous);
        }

        // 1. 부품 확인 (Item, 트랜잭션 밖): 등록된 활성 부품만 (화면 드롭다운도 활성 부품만 보여준다)
        ItemInfo item = itemClient.findBySku(request.sku()).orElse(null);
        if (item == null || !item.active()) {
            throw new BusinessException(ErrorCode.INVALID_ADJUSTMENT_ITEM);
        }

        // 2. DB 변경만 트랜잭션으로 (중간에 예외가 나면 재고 행 생성까지 모두 롤백)
        AdjustmentResult result = transactionTemplate.execute(status -> adjustStock(loginUser, request));
        AdjustmentResponse response = result.response();
        if (!result.created()) {
            return result;  // 재요청: 재고를 바꾸지 않았으므로 조정 로그를 남기지 않는다
        }

        // 3. 기록 (화면 안내서: 같은 사용자의 단시간 반복 조정은 막지 않고 백엔드 로그로 남긴다)
        log.info("재고 조정 adjustmentNo={} by={} warehouse={} sku={} type={} change={} ({} -> {}) reason={}",
                response.adjustmentNo(), response.performedBy(), response.warehouseCode(), response.sku(),
                response.type(), response.quantityChange(), response.previousStock(), response.currentStock(),
                response.reason());
        return result;
    }

    private AdjustmentResult adjustStock(AuthUser loginUser, AdjustmentRequest request) {
        String warehouseCode = request.warehouseCode();
        String sku = request.sku();
        String adjustmentNo = newAdjustmentNo();

        // 0. 요청 키 선점 (멱등성): 처리 기록 행을 INSERT (요청 내용도 함께 기록)
        //    - 0행: 위 0단계 확인 뒤에 같은 키의 요청이 먼저 커밋됨 (같은 키 동시 요청)
        //        같은 내용 -> 재고는 건드리지 않고 처음 결과 (200)
        //        다른 내용 -> 409 ADJUSTMENT_KEY_CONFLICT (200이면 새 내용대로 조정됐다고 오해할 수 있다)
        //    - 같은 키의 요청이 처리 중이면 여기서 기다렸다가, 그 요청이 커밋하면 0행이 된다.
        //      (0단계의 조회는 커밋 전 행을 못 보므로, 동시 요청은 이 INSERT가 막는다)
        //    아래 단계에서 예외(400, 409)가 나면 롤백되어 이 행도 사라진다 -> 같은 키로 다시 시도할 수 있다.
        //    (expectedCurrentStock 검사만으로는 부족하다: 다른 조정으로 현재고가 원래 값으로 돌아오면 재전송이 통과한다)
        int inserted = adjustmentReceiptRepository.insertIfAbsent(request.idempotencyKey(), adjustmentNo,
                warehouseCode, sku, request.type().name(), request.quantity(), request.expectedCurrentStock(),
                request.reason().name(), request.memo(), loginUser.employeeId());
        if (inserted == 0) {
            return new AdjustmentResult(false, findPreviousResult(request).orElseThrow());
        }

        // 1. 창고 검사 + 공유 락: 존재하는 활성 창고만 (본사, 지점 모두. 본문의 참조값 오류이므로 400)
        //    조정이 끝날 때까지 창고 비활성화(FOR UPDATE)는 기다린다 (입고와 같은 방식)
        Warehouse warehouse = warehouseRepository.findByCodeForShare(warehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_ADJUSTMENT_WAREHOUSE));
        if (!warehouse.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_ADJUSTMENT_WAREHOUSE);
        }

        // 2. 재고 행 보장 + 비관적 락 (SELECT ... FOR UPDATE)
        //    없던 부품, 창고 조합은 0으로 만든다 (화면: "현재 재고: 0" -> 신규 추가). 아래에서 실패하면 롤백되어 행도 사라진다.
        //    락: 동시에 들어온 출고, 예약, 다른 조정과 순서대로 처리된다 (갱신 손실 방지)
        stockRepository.insertIfAbsent(warehouseCode, sku);
        Stock stock = stockRepository.findAllForUpdate(warehouseCode, List.of(sku)).getFirst();

        // 3. 동시 수정 충돌: 화면에 보였던 현재 재고와 지금 값이 다르면 그 사이에 누가 바꾼 것 -> 409
        //    (다른 탭, 다른 사용자의 조정 또는 입출고. 화면은 현재 재고를 다시 보여주고 재시도하게 한다)
        //    같은 요청이 두 번 와도(버튼 두 번 클릭) 두 번째는 현재고가 이미 바뀌어 409가 된다
        if (stock.getCurrentStock() != request.expectedCurrentStock()) {
            throw new BusinessException(ErrorCode.STOCK_CHANGED);
        }

        // 4. 조정 후 재고 계산 (유형별 수량 의미)
        int previous = stock.getCurrentStock();
        long target = switch (request.type()) {
            case INCREASE -> (long) previous + request.quantity();
            case DECREASE -> (long) previous - request.quantity();
            case STOCKTAKE -> request.quantity();  // 실측 최종 수량 그대로
        };

        // 5. 결과 검사: 음수 불가, 예약 수량보다 적게 만들 수 없다 (예약분은 다른 주문 몫) -> 400
        //    실사 결과가 지금과 같으면 바꿀 것이 없다 (이력의 변화량은 0일 수 없다) -> 400
        //    현재고는 int라서 2,147,483,647을 넘을 수 없다 -> 400 (넘기면 stock.adjust()의 addExact가 예외를 던져 500이 된다)
        if (target < stock.getReservedStock() || target > Integer.MAX_VALUE) {  // 예약이 0이면 "음수 불가"와 같다
            throw new BusinessException(ErrorCode.INVALID_ADJUSTED_STOCK);
        }
        if (target == previous) {
            throw new BusinessException(ErrorCode.NO_STOCK_CHANGE);
        }

        // 6. 현재고 변경(변경 감지로 커밋 시 UPDATE) + 조정 이력 저장 (처리자 사번, 이름은 로그인 토큰에서)
        int quantityChange = Math.toIntExact(target - previous);
        stock.adjust(quantityChange);
        StockMovement movement = stockMovementRepository.save(StockMovement.adjust(
                warehouseCode, sku, quantityChange, adjustmentNo,
                loginUser.employeeId(), loginUser.name(), request.reason(), request.memo()));

        return new AdjustmentResult(true, AdjustmentResponse.of(request.type(), previous, movement, stock));
    }

    // 재요청 확인: 처리 기록이 없으면 빈 값 (처음 요청)
    // 있으면 처음 요청과 내용이 같을 때 그때 남긴 조정 이력으로 응답을 만든다 (재고는 바꾸지 않는다)
    private Optional<AdjustmentResponse> findPreviousResult(AdjustmentRequest request) {
        AdjustmentReceipt receipt = adjustmentReceiptRepository.findById(request.idempotencyKey()).orElse(null);
        if (receipt == null) {
            return Optional.empty();
        }
        boolean sameRequest = receipt.getWarehouseCode().equals(request.warehouseCode())
                && receipt.getSku().equals(request.sku())
                && receipt.getAdjustmentType() == request.type()
                && receipt.getQuantity() == request.quantity()
                && receipt.getExpectedCurrentStock() == request.expectedCurrentStock()
                && receipt.getReason() == request.reason()
                && Objects.equals(receipt.getMemo(), request.memo());
        if (!sameRequest) {
            throw new BusinessException(ErrorCode.ADJUSTMENT_KEY_CONFLICT);
        }
        StockMovement movement = stockMovementRepository
                .findAllByReferenceNoAndMovementTypeOrderBySkuAsc(receipt.getAdjustmentNo(), MovementType.ADJUST)
                .getFirst();
        Stock stock = stockRepository.findByWarehouseCodeAndSku(receipt.getWarehouseCode(), receipt.getSku())
                .orElseThrow();
        return Optional.of(
                AdjustmentResponse.of(receipt.getAdjustmentType(), receipt.getExpectedCurrentStock(), movement, stock));
    }

    // 조정 번호: ADJ-한국날짜-무작위 8자리 (예: ADJ-20261215-3F9A1C2B). 이력의 referenceNo로 저장한다.
    private static String newAdjustmentNo() {
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "ADJ-" + LocalDate.now(TimeZones.KST).format(DATE) + "-" + random;
    }
}
