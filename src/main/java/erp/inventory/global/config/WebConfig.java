package erp.inventory.global.config;

import erp.inventory.global.auth.LoginUserArgumentResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/*
 * Spring MVC 설정. 직접 만든 리졸버와 인터셉터를 등록한다.
 * (등록하지 않으면 @LoginUser, 파라미터 번호 검사가 동작하지 않는다)
 */
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final LoginUserArgumentResolver loginUserArgumentResolver;
    private final IndexedParameterInterceptor indexedParameterInterceptor;

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(loginUserArgumentResolver);
    }

    // 모든 요청: 파라미터 이름의 잘못된 번호([abc], [256], [-1])를 바인딩 전에 400으로 막는다
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(indexedParameterInterceptor);
    }
}