package erp.inventory.warehouse.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.application.dto.WarehouseUpdateRequest;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/*
 * 창고 수정 동시성 테스트.
 *
 * 요청 A를 TransactionTemplate 트랜잭션 안에서 실행하고 "커밋하지 않은 채로" 잠시 붙잡아 둔다.
 * 그동안 다른 스레드에서 요청 B를 보내, B가 A의 커밋을 기다리는지(락) 확인한다.
 *
 * 주의: 클래스에 @Transactional을 붙이지 않는다.
 * 붙이면 요청 A가 테스트 트랜잭션에 묶여 커밋되지 않으므로(락이 안 풀림),
 * 그리고 커밋 안 된 테스트 데이터는 다른 스레드의 요청 B에게 보이지 않으므로 테스트가 성립하지 않는다.
 * 대신 테스트 전용 창고를 만들고(@BeforeEach) 끝나면 지운다(@AfterEach).
 */
@SpringBootTest
class WarehouseConcurrencyTest {

    private static final String HQ_CODE = "WH-HQ-901";
    private static final String BRANCH_CODE = "WH-BR-901";
    private static final String HQ_CODE_2 = "WH-HQ-902";

    @Autowired
    private WarehouseService warehouseService;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;  // 코드로 트랜잭션 범위를 직접 정한다

    // 요청 B를 다른 스레드(= 다른 트랜잭션)에서 실행하기 위한 실행기
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private Long hqId;
    private Long branchId;
    private Long hqId2;

    @BeforeEach
    void setUp() {
        // 활성 지점이 하나도 없는 본사 + 그 본사를 공급 창고로 쓰는 "비활성" 지점
        hqId = warehouseService.createWarehouse(new WarehouseCreateRequest(
                HQ_CODE, "테스트 본사", WarehouseType.HQ, "서울", null)).id();
        branchId = warehouseService.createWarehouse(new WarehouseCreateRequest(
                BRANCH_CODE, "테스트 지점", WarehouseType.BRANCH, "서울", HQ_CODE)).id();
        warehouseService.updateWarehouse(branchId, new WarehouseUpdateRequest(null, null, null, false));
        // 두 번째 본사 (마지막 활성 본사 검사의 동시성 테스트용)
        hqId2 = warehouseService.createWarehouse(new WarehouseCreateRequest(
                HQ_CODE_2, "테스트 본사2", WarehouseType.HQ, "부산", null)).id();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
        // 지점이 본사 코드를 참조(FK)하므로 지점부터 지운다.
        warehouseRepository.findByCode(BRANCH_CODE).ifPresent(warehouseRepository::delete);
        warehouseRepository.findByCode(HQ_CODE).ifPresent(warehouseRepository::delete);
        warehouseRepository.findByCode(HQ_CODE_2).ifPresent(warehouseRepository::delete);
    }

    @Test
    @DisplayName("같은 창고의 이름 변경과 주소 변경이 동시에 와도 두 변경이 모두 남는다")
    void concurrentUpdatesKeepBothChanges() throws Exception {
        Future<?> requestB = transactionTemplate.execute(status -> {
            // 요청 A: 이름 변경. 아직 커밋 전 (서비스의 @Transactional이 바깥 트랜잭션에 참여)
            warehouseService.updateWarehouse(hqId, new WarehouseUpdateRequest("바뀐 이름", null, null, null));

            // 요청 B: 주소 변경 (다른 스레드)
            Future<?> future = executor.submit(() ->
                    warehouseService.updateWarehouse(hqId, new WarehouseUpdateRequest(null, "바뀐 주소", null, null)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 A가 잡은 락 때문에 기다리는 중

            return future;
        });  // 여기서 A 커밋 -> 락 해제 -> B 진행

        requestB.get(5, TimeUnit.SECONDS);

        Warehouse result = warehouseRepository.findById(hqId).orElseThrow();
        assertThat(result.getName()).isEqualTo("바뀐 이름");     // A의 변경
        assertThat(result.getAddress()).isEqualTo("바뀐 주소");  // B의 변경도 사라지지 않음
    }

    @Test
    @DisplayName("본사 비활성화와 그 본사를 쓰는 지점 재활성화가 동시에 와도 비활성 본사를 공급받는 활성 지점이 생기지 않는다")
    void deactivateHqAndReactivateBranchConcurrently() throws Exception {
        Future<?> requestB = transactionTemplate.execute(status -> {
            // 요청 A: 본사 비활성화 (활성 지점이 없으므로 통과). 아직 커밋 전
            warehouseService.updateWarehouse(hqId, new WarehouseUpdateRequest(null, null, null, false));

            // 요청 B: 그 본사를 공급 창고로 쓰는 지점 재활성화 (다른 스레드)
            Future<?> future = executor.submit(() ->
                    warehouseService.updateWarehouse(branchId, new WarehouseUpdateRequest(null, null, null, true)));

            sleep(500);
            assertThat(future.isDone()).isFalse();  // B는 본사 행의 락 때문에 기다리는 중

            return future;
        });  // 여기서 A 커밋 -> B는 "비활성 본사"를 보게 된다.

        // B는 공급 창고(본사)가 비활성이라 400
        assertThatThrownBy(() -> requestB.get(5, TimeUnit.SECONDS))
                .cause()
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_SUPPLY_WAREHOUSE);

        Warehouse hq = warehouseRepository.findById(hqId).orElseThrow();
        Warehouse branch = warehouseRepository.findById(branchId).orElseThrow();
        assertThat(hq.isActive()).isFalse();
        assertThat(branch.isActive()).isFalse();
    }

    @Test
    @DisplayName("서로 다른 본사 창고 두 곳의 비활성화가 동시에 오면 차례로 처리된다 (마지막 활성 본사가 꺼지는 것 방지)")
    void deactivateTwoHqWarehousesConcurrently() throws Exception {
        Future<?> requestB = transactionTemplate.execute(status -> {
            // 요청 A: 본사 1 비활성화. 활성 본사 목록 전체를 잠근 채 아직 커밋 전
            warehouseService.updateWarehouse(hqId, new WarehouseUpdateRequest(null, null, null, false));

            // 요청 B: 다른 본사(본사 2) 비활성화 (다른 스레드)
            Future<?> future = executor.submit(() ->
                    warehouseService.updateWarehouse(hqId2, new WarehouseUpdateRequest(null, null, null, false)));

            sleep(500);
            // B는 본사 목록 락 때문에 기다리는 중. 기다리지 않으면 둘이 동시에 "다른 활성 본사가 있다"고 보고
            // 남은 본사 두 곳을 모두 끌 수 있다
            assertThat(future.isDone()).isFalse();

            return future;
        });  // 여기서 A 커밋 -> B는 A가 끈 결과를 보고 검사한다

        requestB.get(5, TimeUnit.SECONDS);  // 시드 본사들이 활성이라 B도 성공

        assertThat(warehouseRepository.findById(hqId).orElseThrow().isActive()).isFalse();
        assertThat(warehouseRepository.findById(hqId2).orElseThrow().isActive()).isFalse();
    }

    @Test
    @DisplayName("본사 비활성화가 진행 중이어도 지점 비활성화는 본사 목록 락을 기다리지 않는다 (데드락 방지)")
    void deactivateBranchDoesNotWaitForHqList() throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            // 요청 A: 본사 2 비활성화. 활성 본사 목록 전체를 잠근 채 아직 커밋 전
            warehouseService.updateWarehouse(hqId2, new WarehouseUpdateRequest(null, null, null, false));

            // 요청 B: 지점 비활성화 (다른 스레드). 지점 행만 잠그므로 A를 기다리지 않고 끝나야 한다
            // (지점 수정은 "지점 -> 공급 본사" 순서로 잠근다. 지점 비활성화가 본사 목록부터 잠그면 순서가 엇갈려 데드락 위험)
            Future<?> future = executor.submit(() ->
                    warehouseService.updateWarehouse(branchId, new WarehouseUpdateRequest(null, null, null, false)));

            try {
                future.get(3, TimeUnit.SECONDS);  // A가 커밋하기 전에 끝난다
            } catch (Exception e) {
                throw new IllegalStateException("지점 비활성화가 본사 비활성화를 기다렸다", e);
            }
        });
    }

    // Thread.sleep의 checked 예외를 감싸는 도우미 (람다 안에서 쓰기 위해)
    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
