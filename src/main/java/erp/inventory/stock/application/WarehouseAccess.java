package erp.inventory.stock.application;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;

import java.util.List;

/*
 * 조회 API의 소속 격리 규칙 (재고 목록 S1, KPI, 부품 상세 S3, 이동 이력 M1 공통).
 *   HQ(ADMIN, HQ_MANAGER, HQ_STAFF): 요청한 창고들 (요청하지 않으면 빈 목록 = 전체)
 *   지점(BRANCH_MANAGER, BRANCH_STAFF): 자기 창고(tenancyCode)만. 다른 창고가 하나라도 있으면 403
 * 전제: 지점 사용자의 소속 코드(tenancyCode) = 지점 창고 코드 (예: WH-BR-001)
 *
 * 보안 규칙이 서비스마다 따로 있으면 한쪽만 고쳐지는 실수가 생기므로 한곳에 둔다.
 * 같은 패키지(stock.application)의 서비스만 쓰므로 public을 붙이지 않는다.
 */
final class WarehouseAccess {

    private WarehouseAccess() {
    }

    // 반환: 조회할 창고 코드 목록 (빈 목록 = 전체 창고)
    static List<String> resolveWarehouseCodes(AuthUser loginUser, List<String> requestedCodes) {
        if (!loginUser.hasAnyRole(Role.BRANCH_MANAGER, Role.BRANCH_STAFF)) {
            return requestedCodes;
        }
        String ownCode = loginUser.tenancyCode();
        if (ownCode == null || requestedCodes.stream().anyMatch(code -> !code.equals(ownCode))) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return List.of(ownCode);
    }
}
