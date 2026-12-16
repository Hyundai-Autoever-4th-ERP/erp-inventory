package erp.inventory.global.config;

import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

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
 * 그래서 번호는 비어 있거나([] : axios 등의 기본 배열 형식) 0~255 숫자만 허용하고, 나머지는 400으로 막는다.
 * (NumberFormatException 같은 일반 예외를 전부 400으로 바꾸지 않는다: 서버 코드의 진짜 버그까지 400으로 숨겨진다)
 */
@Component
public class IndexedParameterInterceptor implements HandlerInterceptor {

    // Spring의 목록 자동 늘리기 한도(autoGrowCollectionLimit 기본 256) -> 번호는 0~255
    private static final int MAX_INDEX = 255;

    // 파라미터 이름 안의 [..] 한 묶음. 예: warehouseCodes[12] -> "12"
    private static final Pattern BRACKET = Pattern.compile("\\[([^\\[\\]]*)\\]");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        for (String name : request.getParameterMap().keySet()) {
            if (!isValidName(name)) {
                // preHandle에서 던진 예외도 GlobalExceptionHandler가 처리한다 -> 400 INVALID_INPUT_VALUE
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
        return true;  // 통과: 컨트롤러로 진행
    }

    // [..]가 없으면 통과. 있으면 모든 [..]의 번호가 허용 범위이고, 짝이 안 맞는 [ ]가 남지 않아야 한다
    private static boolean isValidName(String name) {
        if (name.indexOf('[') < 0 && name.indexOf(']') < 0) {
            return true;  // 대부분의 파라미터 (warehouseCodes, page ...)
        }
        Matcher matcher = BRACKET.matcher(name);
        while (matcher.find()) {
            if (!isAllowedIndex(matcher.group(1))) {
                return false;
            }
        }
        String rest = matcher.replaceAll("");  // [..] 묶음을 지운 나머지 (예: "warehouseCodes[0" -> 묶음 없음 그대로)
        return rest.indexOf('[') < 0 && rest.indexOf(']') < 0;
    }

    // 빈 번호([])이거나 0~255 숫자 (01처럼 앞에 0이 붙어도 숫자면 허용)
    private static boolean isAllowedIndex(String index) {
        if (index.isEmpty()) {
            return true;
        }
        if (index.length() > 3 || !index.chars().allMatch(Character::isDigit)) {
            return false;  // 숫자가 아니거나(abc, -1, " 1") 너무 길다 (3자리 넘으면 255보다 크다)
        }
        return Integer.parseInt(index) <= MAX_INDEX;
    }
}
