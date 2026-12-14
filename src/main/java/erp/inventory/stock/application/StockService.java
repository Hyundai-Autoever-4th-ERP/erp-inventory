package erp.inventory.stock.application;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.global.response.PageResponse;
import erp.inventory.stock.application.dto.StockResponse;
import erp.inventory.stock.application.dto.StockSearchRequest;
import erp.inventory.stock.domain.Stock;
import erp.inventory.stock.domain.StockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static erp.inventory.stock.domain.StockSpecifications.*;

/*
 * 재고 조회 서비스.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockService {

    private final StockRepository stockRepository;

    // S1. 전사 재고 목록 (필터, 검색, 상태, 페이지)
    public PageResponse<StockResponse> getStocks(AuthUser loginUser, StockSearchRequest request) {
        // 1. 조회할 창고 결정 (지점 사용자는 자기 창고로 고정)
        String warehouseCode = resolveWarehouseCode(loginUser, request.warehouseCode());

        // 2. 값이 있는 조건만 모은다
        List<Specification<Stock>> conditions = new ArrayList<>();
        if (warehouseCode != null) {
            conditions.add(warehouseCodeEquals(warehouseCode));
        }
        if (request.sku() != null) {
            conditions.add(skuContains(request.sku()));
        }
        if (request.status() != null) {
            conditions.add(statusIs(request.status()));
        }

        // 3. 정렬: 창고 코드 -> sku (이 둘은 함께 유일하므로 페이지가 바뀌어도 순서가 흔들리지 않는다)
        Pageable pageable = PageRequest.of(request.page(), request.size(), Sort.by("warehouseCode", "sku"));

        // 4. 조회 (allOf: 조건들을 AND로 묶음, 빈 목록이면 조건 없음)
        //    Page는 내용(content)과 전체 개수(COUNT 쿼리)를 함께 가진다.
        Page<StockResponse> page = stockRepository.findAll(Specification.allOf(conditions), pageable)
                .map(StockResponse::from);
        return PageResponse.from(page);
    }

    // 소속 격리: HQ(ADMIN, HQ_MANAGER, HQ_STAFF)는 요청한 창고(없으면 전체),
    // 지점(BRANCH_MANAGER, BRANCH_STAFF)은 자기 창고(tenancyCode)만. 다른 창고를 요청하면 403
    private String resolveWarehouseCode(AuthUser loginUser, String requestedCode) {
        if (!loginUser.hasAnyRole(Role.BRANCH_MANAGER, Role.BRANCH_STAFF)) {
            return requestedCode;
        }
        String ownCode = loginUser.tenancyCode();  // 지점 사용자의 소속 코드 = 지점 창고 코드 (예: WH-BR-001)
        if (ownCode == null || (requestedCode != null && !requestedCode.equals(ownCode))) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return ownCode;
    }
}
