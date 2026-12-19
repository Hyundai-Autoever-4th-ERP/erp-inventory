package erp.inventory.warehouse.application;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import erp.inventory.warehouse.application.dto.WarehouseSearchRequest;
import erp.inventory.warehouse.application.dto.WarehouseSort;
import erp.inventory.warehouse.application.dto.WarehouseUpdateRequest;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;

import erp.inventory.warehouse.domain.WarehouseType;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/*
 * 창고 서비스.
 */
@Service                        // 스프링 빈으로 등록
@RequiredArgsConstructor        // final 필드를 받는 생성자 생성 -> 생성자 주입
@Transactional(readOnly = true) // 클래스 전체 기본값: 읽기 전용 트랜잭션
public class WarehouseService {

    private final WarehouseRepository warehouseRepository;

    public String getSupplyCode(String branchCode) {
        return warehouseRepository.findActiveSupplyCode(branchCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.WAREHOUSE_NOT_FOUND));
    }

    // W2. 창고 목록 조회: 통합 검색(창고명, 코드), 유형, 활성 여부 필터 + 정렬
    // 창고는 수십 개(현재 85개)라서 전부 읽고 메모리에서 거르고 정렬한다 (재고 목록 S1과 같은 방식)
    // 페이지는 나누지 않고 배열로 응답한다: 다른 화면의 창고 드롭다운과 배포 확인(data가 배열)이 이 형식을 쓴다
    public List<WarehouseResponse> getWarehouses(WarehouseSearchRequest request) {
        return warehouseRepository.findAllByOrderByCodeAsc().stream()
                .filter(warehouse -> matchesKeyword(warehouse, request.keyword()))
                .filter(warehouse -> request.type() == null || warehouse.getType() == request.type())
                .filter(warehouse -> request.active() == null || warehouse.isActive() == request.active())
                .sorted(comparator(request.sort(), request.direction()))
                .map(WarehouseResponse::from)   // 엔티티 하나하나를 DTO로 변환
                .toList();
    }

    // W3. 창고 상세 조회. 없으면 WAREHOUSE_NOT_FOUND 예외
    public WarehouseResponse getWarehouse(Long warehouseId) {
        Warehouse warehouse = warehouseRepository.findById(warehouseId)  // Optional<Warehouse> 반환
                .orElseThrow(() -> new BusinessException(ErrorCode.WAREHOUSE_NOT_FOUND));
        return WarehouseResponse.from(warehouse);
    }

    // W1. 창고 등록
    @Transactional  // 클래스 기본값(readOnly = true)을 덮어써서 쓰기 가능한 트랜잭션으로
    public WarehouseResponse createWarehouse(WarehouseCreateRequest request) {
        // 1. 코드 중복 검사 -> 400 (화면 안내서 기준)
        if (warehouseRepository.existsByCode(request.code())) {
            throw new BusinessException(ErrorCode.DUPLICATE_WAREHOUSE_CODE);
        }

        // 2. 유형별 공급 창고 규칙 검사 -> 400
        validateSupplyWarehouse(request.type(), request.supplyWarehouseCode());

        // 3. 생성 -> 저장 -> 응답 DTO 변환
        Warehouse warehouse = Warehouse.create(
                request.code(), request.name(), request.type(),
                request.address(), request.supplyWarehouseCode());
        try {
            // saveAndFlush: INSERT를 "지금 바로" 실행 -> 유니크 위반이 이 try 안에서 발생하도록 보장
            return WarehouseResponse.from(warehouseRepository.saveAndFlush(warehouse));
        } catch (DataIntegrityViolationException e) {
            // 동시에 같은 코드로 요청이 들어와 1번 중복 검사를 둘 다 통과한 경우,
            // DB의 UNIQUE 제약이 나중 요청을 막는다 -> 500 대신 400으로 응답
            throw new BusinessException(ErrorCode.DUPLICATE_WAREHOUSE_CODE);
        }
    }

    // W4. 창고 수정, 비활성화 (PATCH: 보낸 값만 변경)
    @Transactional  // 쓰기 트랜잭션 + 변경 감지로 UPDATE (save 호출 없음)
    public WarehouseResponse updateWarehouse(Long warehouseId, WarehouseUpdateRequest request) {
        // 0. 본사 창고 비활성화 요청이면 활성 본사 창고를 먼저 모두 잠근다 (id 순, 본사는 몇 개뿐)
        //    마지막 활성 본사 창고 검사용: 두 요청이 남은 본사 두 곳을 동시에 끄면 서로 "다른 본사가 있다"고 보고
        //    둘 다 성공해 활성 본사가 0개가 될 수 있다. 본사 목록을 먼저 잠그면 한 요청씩 차례로 검사한다.
        //    - 대상보다 먼저 잠근다: 본사 비활성화 요청끼리 같은 순서(본사 목록 -> 대상)로 잠가야 데드락이 없다
        //    - 지점 비활성화는 잠그지 않는다: 지점 수정은 "지점 -> 공급 본사" 순서로 잠그므로,
        //      지점 비활성화가 "본사 목록 -> 지점" 순서로 잠그면 서로 상대의 락을 기다리는 데드락이 생길 수 있다
        boolean deactivatingHq = Boolean.FALSE.equals(request.active())
                && warehouseRepository.findTypeById(warehouseId).orElse(null) == WarehouseType.HQ;
        List<Warehouse> activeHqWarehouses = deactivatingHq
                ? warehouseRepository.findAllActiveByTypeForUpdate(WarehouseType.HQ)
                : List.of();

        // 1. 대상 조회 + 비관적 락 -> 없으면 404
        //    같은 창고를 수정하는 다른 요청은 이 트랜잭션이 끝날 때까지 기다린다.
        //    (동시 수정 시 갱신 손실 방지, 본사 비활성화 검사 도중 지점 재활성화가 끼어드는 것 방지)
        Warehouse warehouse = warehouseRepository.findByIdForUpdate(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.WAREHOUSE_NOT_FOUND));

        // 2. 이름, 주소 변경 (null이면 엔티티가 알아서 건너뜀)
        warehouse.changeInfo(request.name(), request.address());

        // 3. 공급 창고 변경: 보냈을 때만 W1과 같은 규칙으로 검사 후 변경
        //    (본사 창고에 공급 창고를 지정하면 validateSupplyWarehouse가 400)
        if (request.supplyWarehouseCode() != null) {
            validateSupplyWarehouse(warehouse.getType(), request.supplyWarehouseCode());
            warehouse.changeSupplyWarehouse(request.supplyWarehouseCode());
        }

        // 4. 활성 상태 변경
        //    Boolean.TRUE.equals(...): active가 null이어도 NPE 없이 false를 돌려준다.
        if (Boolean.TRUE.equals(request.active())) {
            // 재활성화: 지점이면 공급 창고가 지금도 활성 본사인지 다시 확인 (본사는 통과)
            validateSupplyWarehouse(warehouse.getType(), warehouse.getSupplyWarehouseCode());
            warehouse.activate();
        } else if (Boolean.FALSE.equals(request.active())) {
            // 비활성화: 이 창고에서 물건을 받는 활성 지점이 있으면 거부 -> 409
            if (warehouseRepository.existsBySupplyWarehouseCodeAndActiveTrue(warehouse.getCode())) {
                throw new BusinessException(ErrorCode.WAREHOUSE_IN_USE);
            }
            // 마지막 활성 본사 창고는 끌 수 없다 -> 409 (본사가 하나도 없으면 입고, 출고를 받을 창고가 없다)
            boolean otherActiveHqExists = activeHqWarehouses.stream()
                    .anyMatch(hq -> !hq.getId().equals(warehouse.getId()));
            if (warehouse.getType() == WarehouseType.HQ && warehouse.isActive() && !otherActiveHqExists) {
                throw new BusinessException(ErrorCode.LAST_ACTIVE_HQ_WAREHOUSE);
            }
            warehouse.deactivate();
        }
        // active가 null이면 아무것도 안 함

        // 5. 변경된 엔티티를 그대로 응답 (DB 반영은 트랜잭션 커밋 때 변경 감지로)
        return WarehouseResponse.from(warehouse);
    }

    // 공급 창고 규칙
    // - 본사(HQ): 공급 창고가 없어야 한다.
    // - 지점(BRANCH): 공급 창고가 필수이며, 존재하는 "활성", "본사" 창고여야 한다.
    // 통합 검색: 창고 코드 또는 창고명에 검색어가 들어 있는가 (대소문자 무시)
    private static boolean matchesKeyword(Warehouse warehouse, String keyword) {
        if (keyword == null) {
            return true;
        }
        String lowerKeyword = keyword.toLowerCase(Locale.ROOT);
        return warehouse.getCode().toLowerCase(Locale.ROOT).contains(lowerKeyword)
                || warehouse.getName().toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    // 정렬 기준 -> 비교 규칙
    // 같은 값끼리는 창고 코드 오름차순으로 남는다 (방향과 상관없이):
    // 입력이 코드 순(findAllByOrderByCodeAsc)이고, 순서 있는 스트림의 sorted는 같은 값의 원래 순서를 유지한다(stable)
    private static Comparator<Warehouse> comparator(WarehouseSort sort, Sort.Direction direction) {
        return switch (sort) {
            case CODE -> by(Warehouse::getCode, direction);
            case NAME -> by(Warehouse::getName, direction);
            case TYPE -> by(Warehouse::getType, direction);
            case SUPPLY_WAREHOUSE -> by(Warehouse::getSupplyWarehouseCode, direction);
            case ACTIVE -> by(Warehouse::isActive, direction);
        };
    }

    // 값 하나로 비교. 값이 없으면(본사의 공급 창고) 방향과 상관없이 맨 뒤
    private static <T extends Comparable<? super T>> Comparator<Warehouse> by(
            Function<Warehouse, T> key, Sort.Direction direction) {
        Comparator<T> order = direction.isAscending() ? Comparator.naturalOrder() : Comparator.reverseOrder();
        return Comparator.comparing(key, Comparator.nullsLast(order));
    }

    private void validateSupplyWarehouse(WarehouseType type, String supplyWarehouseCode) {
        if (type == WarehouseType.HQ) {
            if (supplyWarehouseCode != null) {
                throw new BusinessException(ErrorCode.INVALID_SUPPLY_WAREHOUSE);
            }
            return;   // 본사는 여기서 검사 끝
        }

        // 여기서부터는 지점(BRANCH)
        if (supplyWarehouseCode == null) {
            throw new BusinessException(ErrorCode.INVALID_SUPPLY_WAREHOUSE);
        }
        // 공급 본사 행에 락: 그 본사를 비활성화하는 요청과 동시에 진행되지 않게 한다.
        Warehouse supply = warehouseRepository.findByCodeForUpdate(supplyWarehouseCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_SUPPLY_WAREHOUSE));  // 없는 코드
        if (supply.getType() != WarehouseType.HQ || !supply.isActive()) {  // 지점이거나 비활성
            throw new BusinessException(ErrorCode.INVALID_SUPPLY_WAREHOUSE);
        }
    }
}
