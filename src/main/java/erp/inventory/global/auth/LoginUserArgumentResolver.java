package erp.inventory.global.auth;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.Objects;

/*
 * @LoginUser AuthUser 파라미터에 값을 채워주는 리졸버.
 * 스프링이 컨트롤러 메서드를 호출하기 직전에 실행된다.
 */
@Component
@RequiredArgsConstructor
public class LoginUserArgumentResolver implements HandlerMethodArgumentResolver {

    private final JwtPayloadDecoder jwtPayloadDecoder;

    // 이 리졸버가 처리할 파라미터인가? (@LoginUser가 붙은 AuthUser 타입)
    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(LoginUser.class)
                && parameter.getParameterType().equals(AuthUser.class);
    }

    // 파라미터에 넣을 값을 만든다.
    @Override
    public AuthUser resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                    NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        // 1. 헤더에서 토큰을 읽어 사용자 정보로 변환 (실패 시 401)
        AuthUser authUser = jwtPayloadDecoder.decode(webRequest.getHeader(HttpHeaders.AUTHORIZATION));

        // 2. @LoginUser(role = ...)에 지정한 역할이 있으면 검사 (불일치 시 403)
        Role[] allowedRoles = Objects.requireNonNull(parameter.getParameterAnnotation(LoginUser.class)).roles();
        if (allowedRoles.length > 0 && !authUser.hasAnyRole(allowedRoles)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return authUser;
    }
}
