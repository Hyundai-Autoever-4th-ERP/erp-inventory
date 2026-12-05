package erp.inventory.global.auth;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/*
 * Authorization 헤더의 JWT에서 payload를 꺼내 AuthUser로 바꾼다.
 * 서명 검증은 게이트웨이가 이미 했으므로 여기서는 하지 않는다.
 *
 * JWT 구조: header.payload.signature (각 부분은 Base64URL로 인코딩된 문자열)
 */
@Component
@RequiredArgsConstructor
public class JwtPayloadDecoder {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JsonMapper jsonMapper;  // 스프링이 등록해둔 JSON 변환기(Jackson 3)

    public AuthUser decode(String authorizationHeader) {
        // 1. "Bearer "로 시작하는지 확인
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        // 2. 점(.)으로 나눠서 정확히 3조각인지 확인
        String[] parts = authorizationHeader.substring(BEARER_PREFIX.length()).split("\\.");
        if (parts.length != 3) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }

        try {
            // 3. 가운데 조각(payload)을 Base64URL 디코딩 -> JSON -> AuthUser
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            AuthUser authUser = jsonMapper.readValue(payload, AuthUser.class);

            // 4. 꼭 필요한 값이 비어 있으면 거부 (사번은 빈 문자열, 공백도 거부)
            if (authUser.employeeId() == null || authUser.employeeId().isBlank() || authUser.role() == null) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            return authUser;
        } catch (IllegalArgumentException | JacksonException e) {
            // Base64 형식 오류, JSON 형식 오류, 모르는 role 값 등
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }
}
