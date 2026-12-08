package erp.inventory.global.auth;

/*
 * 사용자 역할. 토큰 payload의 "role" 값과 이름이 같아야 한다.
 */
public enum Role {
    ADMIN,
    HQ_MANAGER,
    HQ_STAFF,
    BRANCH_MANAGER,
    BRANCH_STAFF
}
