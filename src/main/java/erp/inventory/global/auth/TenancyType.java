package erp.inventory.global.auth;

/*
 * 사용자 소속 유형. 토큰 payload의 "tenacyType" 값.
 */
public enum TenancyType {
    HQ,     // 본사
    BRANCH  // 지점
}
