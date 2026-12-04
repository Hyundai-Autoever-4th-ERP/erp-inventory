package erp.inventory.global.auth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;

/*
 * 토큰 payload에서 꺼낸 로그인 사용자 정보.
 * JSON을 그대로 이 record로 변환한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true) // userStatus, iat, exp 등 안 쓰는 필드는 무시
public record AuthUser(
        @JsonProperty("sub") String employeeId,  // JWT 표준 필드명 "sub"를 의미 있는 이름(사번)으로 받는다.
        String name,
        Role role,
        TenancyType tenancyType,
        String tenancyCode                        // 소속 코드 (지점이면 지점 코드)
) {

    // 주어진 역할 중 하나라도 해당하면 true
    public boolean hasAnyRole(Role... roles) {
        return Arrays.asList(roles).contains(role);
    }
}
