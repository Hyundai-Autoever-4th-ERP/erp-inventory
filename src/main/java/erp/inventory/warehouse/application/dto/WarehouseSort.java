package erp.inventory.warehouse.application.dto;

/*
 * W2. 창고 목록 정렬 기준. 창고 관리 화면의 컬럼 헤더 클릭에 대응한다. (기본: 창고 코드 오름차순)
 * 같은 값끼리는 창고 코드 오름차순으로 고정한다 (WarehouseService 참고).
 */
public enum WarehouseSort {
    CODE,              // 창고 코드
    NAME,              // 창고명
    TYPE,              // 유형 (선언 순서: HQ -> BRANCH)
    SUPPLY_WAREHOUSE,  // 소속 지점 칸 = 공급 창고 코드 (본사는 값이 없어 방향과 상관없이 맨 뒤)
    ACTIVE             // 상태 (오름차순: 비활성 -> 활성)
}
