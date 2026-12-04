package erp.inventory.global.auth;

import io.swagger.v3.oas.annotations.Parameter;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/*
 * 컨트롤러 파라미터에 붙이면 로그인 사용자(AuthUser)를 넣어준다.
 * roles를 지정하면 그 역할만 허용한다. (비우면 로그인만 확인)
 *
 * 예: @LoginUser(roles = Role.HQ_MANAGER) AuthUser loginUser
 */
@Target(ElementType.PARAMETER)      // 메서드 파라미터에만 붙일 수 있다.
@Retention(RetentionPolicy.RUNTIME) // 실행 중에도 어노테이션 정보를 읽을 수 있게 유지
@Parameter(hidden = true)           // Swagger 요청 입력칸에 AuthUser가 나타나지 않게 숨김
public @interface LoginUser {

    Role[] roles() default {};
}
