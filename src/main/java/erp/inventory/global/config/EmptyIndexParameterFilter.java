package erp.inventory.global.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/*
 * 빈 번호 배열 형식(name[]=A&name[]=B)을 반복 형식(name=A&name=B)으로 바꿔서 컨트롤러에 넘긴다.
 *
 * axios 같은 프론트 라이브러리는 배열을 기본으로 warehouseCodes[]=A&warehouseCodes[]=B 로 보낸다.
 * Spring은 이 형식의 값이 하나면 목록으로 잘 받지만, 여러 개면 "A,B" 한 글자열로 합쳐 버린다.
 * -> 창고 코드 "A,B"는 없으므로 오류 없이 0건이 조회된다 (화면에서 창고를 2개 고르면 빈 목록)
 * 그래서 컨트롤러에 가기 전에 이름 끝의 []를 떼고 같은 이름의 값끼리 합친다.
 * (필터는 Spring MVC보다 먼저, 모든 요청에 실행된다. []가 없는 요청은 그대로 넘긴다)
 *
 * 합치기 전의 원래 이름은 요청 속성(ORIGINAL_PARAMETER_NAMES)에 남긴다:
 * IndexedParameterInterceptor가 원래 이름으로 형식을 검사해야 movementTypes[0]과 movementTypes[] 섞기,
 * warehouseCodes[0][] 같은 잘못된 이름을 합친 뒤의 이름에 가려지지 않고 400으로 막을 수 있다.
 */
@Component
public class EmptyIndexParameterFilter extends OncePerRequestFilter {

    private static final String EMPTY_INDEX = "[]";

    // 합치기 전 원래 파라미터 이름 목록을 담는 요청 속성 이름
    public static final String ORIGINAL_PARAMETER_NAMES = EmptyIndexParameterFilter.class.getName() + ".originalNames";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean hasEmptyIndex = request.getParameterMap().keySet().stream()
                .anyMatch(name -> name.endsWith(EMPTY_INDEX));
        if (!hasEmptyIndex) {
            chain.doFilter(request, response);
            return;
        }
        request.setAttribute(ORIGINAL_PARAMETER_NAMES, Set.copyOf(request.getParameterMap().keySet()));
        chain.doFilter(new MergedParameterRequest(request), response);
    }

    // 파라미터만 바꾼 요청 (나머지 헤더, 본문 등은 원래 요청 그대로)
    private static class MergedParameterRequest extends HttpServletRequestWrapper {

        private final Map<String, String[]> parameters;

        MergedParameterRequest(HttpServletRequest request) {
            super(request);
            // 이름 끝의 []를 뗀 이름으로 값 모으기 (순서 유지). 예: {codes[]: [A, B], codes: [C]} -> {codes: [A, B, C]}
            Map<String, List<String>> merged = new LinkedHashMap<>();
            request.getParameterMap().forEach((name, values) -> {
                String key = name.endsWith(EMPTY_INDEX) ? name.substring(0, name.length() - EMPTY_INDEX.length()) : name;
                merged.computeIfAbsent(key, k -> new ArrayList<>()).addAll(Arrays.asList(values));
            });
            Map<String, String[]> result = new LinkedHashMap<>();
            merged.forEach((name, values) -> result.put(name, values.toArray(String[]::new)));
            this.parameters = Collections.unmodifiableMap(result);
        }

        // Spring은 아래 메서드들로 파라미터를 읽는다 -> 모두 바꾼 값을 돌려준다
        @Override
        public String getParameter(String name) {
            String[] values = parameters.get(name);
            return (values == null) ? null : values[0];
        }

        @Override
        public String[] getParameterValues(String name) {
            String[] values = parameters.get(name);
            return (values == null) ? null : values.clone();  // 복사본: 받은 쪽이 바꿔도 원본은 그대로
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            return parameters;
        }

        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.enumeration(parameters.keySet());
        }
    }
}
