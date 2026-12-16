package erp.inventory.global.config;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * 쿼리 파라미터 이름의 번호([..]) 검사. 컨트롤러가 파라미터를 객체로 바꾸기(바인딩) 전에 실행된다.
 *
 * Spring은 warehouseCodes[0]=A 처럼 번호 붙은 파라미터를 목록의 0번 자리로 받는다. 그런데 번호가 이상하면
 * 바인딩 중에 예외가 나고, 이 예외는 우리 예외 처리(GlobalExceptionHandler)로 오지 않아 500이 된다.
 *   - [abc], [ 1]: 숫자가 아님 -> NumberFormatException
 *   - [256] 이상: Spring이 목록을 자동으로 늘리는 한도(256칸)를 넘음 -> IndexOutOfBoundsException
 *   - [-1]: 조용히 무시되어 필터 없이 전체가 조회된다
 *   - [][0], [0][]: 괄호가 두 번 이어짐 -> Spring이 번호 ""를 숫자로 읽다가 NumberFormatException
 *   - [00], [01]: 숫자로는 0, 1이지만 Spring은 "warehouseCodes[00]"을 목록 자리로 보지 않아 조건이 사라진다 (전체 조회)
 *
 * 그래서 이름 규칙을 하나로 정하고, 나머지는 400으로 막는다.
 *   - 괄호는 이름 끝에 한 번만: name, name[], name[번호]
 *   - 번호는 0~255, 앞에 0을 붙이지 않는다 (0은 그대로 허용)
 *   - 같은 이름에 번호 있는 형식(name[0])과 번호 없는 형식(name, name[])을 섞지 않는다
 *     (섞으면 Spring이 둘을 다른 이름으로 받아 한쪽 값이 검증에서 빠진다. name과 name[]끼리는 필터가 합친다)
 * (NumberFormatException 같은 일반 예외를 전부 400으로 바꾸지 않는다: 서버 코드의 진짜 버그까지 400으로 숨겨진다)
 */
@Component
public class IndexedParameterInterceptor implements HandlerInterceptor {

    // Spring의 목록 자동 늘리기 한도(autoGrowCollectionLimit 기본 256) -> 번호는 0~255
    private static final int MAX_INDEX = 255;

    // 허용하는 이름: 괄호 없는 이름 + (끝에 [] 또는 [번호] 한 번). 번호는 0 또는 1~999 (앞에 0 없음)
    // 예: warehouseCodes, warehouseCodes[], warehouseCodes[12] / 거절: warehouseCodes[][0], warehouseCodes[01]
    private static final Pattern NAME = Pattern.compile("([^\\[\\]]+)(?:\\[(0|[1-9][0-9]{0,2})?\\])?");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!isValidNames(originalNames(request))) {
            // preHandle에서 던진 예외도 GlobalExceptionHandler가 처리한다 -> 400 INVALID_INPUT_VALUE
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return true;  // 통과: 컨트롤러로 진행
    }

    // [] 변환 필터가 이름을 합쳤다면 합치기 전 원래 이름으로 검사한다 (합친 이름에는 섞기, [0][] 같은 흔적이 남지 않는다)
    @SuppressWarnings("unchecked")
    private static Set<String> originalNames(HttpServletRequest request) {
        Object names = request.getAttribute(EmptyIndexParameterFilter.ORIGINAL_PARAMETER_NAMES);
        return (names != null) ? (Set<String>) names : request.getParameterMap().keySet();
    }

    private static boolean isValidNames(Set<String> names) {
        Map<String, Boolean> indexedByBase = new HashMap<>();  // 괄호를 뗀 이름 -> 번호 있는 형식인가
        for (String name : names) {
            Matcher matcher = NAME.matcher(name);
            if (!matcher.matches()) {
                return false;  // 괄호가 두 번, 짝이 안 맞음, 숫자가 아님, 앞에 0, 4자리 이상
            }
            String index = matcher.group(2);  // [번호]의 번호. name, name[]이면 null
            if (index != null && Integer.parseInt(index) > MAX_INDEX) {
                return false;
            }
            Boolean previous = indexedByBase.put(matcher.group(1), index != null);
            if (previous != null && previous != (index != null)) {
                return false;  // 같은 이름에 번호 있는 형식과 없는 형식이 섞임
            }
        }
        return true;
    }
}
