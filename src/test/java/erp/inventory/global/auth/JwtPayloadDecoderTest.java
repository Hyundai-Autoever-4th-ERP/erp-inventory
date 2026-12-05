package erp.inventory.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/*
 * 스프링 없이 디코더만 단독으로 검증한다(단위 테스트). DB도 필요 없어서 빠르다.
 */
class JwtPayloadDecoderTest {

    private final JwtPayloadDecoder decoder = new JwtPayloadDecoder(JsonMapper.builder().build());

    // 테스트용 토큰 생성: 서명은 검증하지 않으므로 아무 문자열이어도 된다.
    private static String bearer(String payloadJson) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS384\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".signature";
    }

    @Test
    @DisplayName("토큰 payload에서 사용자 정보를 꺼낸다")
    void decode() {
        String token = bearer("""
                {"sub": "HQ001", "name": "김영희", "role": "HQ_MANAGER",
                 "tenancyType": "HQ", "tenancyCode": "HQ", "userStatus": "ACTIVE",
                 "tokenType": "ACCESS", "iat": 1796352888, "exp": 1796356488}
                """);

        AuthUser authUser = decoder.decode(token);

        assertThat(authUser.employeeId()).isEqualTo("HQ001");
        assertThat(authUser.name()).isEqualTo("김영희");
        assertThat(authUser.role()).isEqualTo(Role.HQ_MANAGER);
        assertThat(authUser.tenancyType()).isEqualTo(TenancyType.HQ);
        assertThat(authUser.tenancyCode()).isEqualTo("HQ");
    }

    @Test
    @DisplayName("Authorization 헤더가 없으면 UNAUTHORIZED")
    void noHeader() {
        assertThatThrownBy(() -> decoder.decode(null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("토큰 형식이 잘못되면 UNAUTHORIZED")
    void malformed() {
        // 점(.)이 없는 문자열
        assertThatThrownBy(() -> decoder.decode("Bearer not-a-jwt"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
        // payload가 Base64가 아님
        assertThatThrownBy(() -> decoder.decode("Bearer a.%%%.c"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
        // 모르는 역할
        assertThatThrownBy(() -> decoder.decode(bearer("{\"sub\":\"X\",\"role\":\"UNKNOWN\"}")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("사번(sub)이 빈 문자열이거나 공백이면 UNAUTHORIZED")
    void blankEmployeeId() {
        // 빈 문자열
        assertThatThrownBy(() -> decoder.decode(bearer("{\"sub\":\"\",\"role\":\"HQ_MANAGER\"}")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
        // 공백만 있는 문자열
        assertThatThrownBy(() -> decoder.decode(bearer("{\"sub\":\"\",\"role\":\"HQ_MANAGER\"}")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNAUTHORIZED);
    }
}
