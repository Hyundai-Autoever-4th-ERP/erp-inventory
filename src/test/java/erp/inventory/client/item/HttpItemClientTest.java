package erp.inventory.client.item;

import com.sun.net.httpserver.HttpServer;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/*
 * HttpItemClient 테스트. 실제 Item 서비스 대신 테스트 안에서 작은 HTTP 서버를 띄워 응답을 흉내 낸다.
 * (JDK에 들어 있는 com.sun.net.httpserver.HttpServer 사용. 포트 0 = 비어 있는 아무 포트)
 * 확인하는 것: 요청 경로와 파라미터, 토큰 전달, 여러 페이지 이어 받기, 오류 응답 -> 401/503 변환
 */
class HttpItemClientTest {

    private static final String TOKEN = "Bearer test-token";

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();       // 받은 요청 (경로?쿼리)
    private final List<String> authorizations = new CopyOnWriteArrayList<>(); // 받은 Authorization 헤더
    private volatile int responseStatus;                                       // 돌려줄 상태 코드
    private volatile Function<String, String> responseBody;                    // page 파라미터 값 -> 돌려줄 본문

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // /api/v1/items 요청 -> 받은 경로와 헤더를 기록하고, respond()로 정한 응답을 돌려준다
        server.createContext("/api/v1/items", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            requests.add(exchange.getRequestURI().getPath() + "?" + query);
            authorizations.add(exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION));
            String page = query.replaceAll(".*page=(\\d+).*", "$1");
            byte[] body = responseBody.apply(page).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();

        // 지금 처리 중인 사용자 요청이 있는 것처럼 만든다 (HttpItemClient가 여기서 토큰을 읽는다)
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.AUTHORIZATION, TOKEN);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("로그인 사용자 토큰을 전달하고, 여러 페이지면 마지막 페이지까지 이어서 받는다")
    void findAllPages() {
        respond(200, page -> page.equals("0")
                ? itemPage("""
                    {"id": 1, "sku": "OIL-FLT-001", "name": "오일필터", "category": "엔진/필터", "unit": "EA", "active": true}
                    """, 2)
                : itemPage("""
                    {"id": 2, "sku": "WPR-BLD-22", "name": "와이퍼 블레이드 22인치", "category": "외장·기타", "unit": "EA", "active": false}
                    """, 2));

        List<ItemInfo> items = client().findAll();

        assertThat(items).containsExactly(
                new ItemInfo("OIL-FLT-001", "오일필터", "엔진/필터", true),
                new ItemInfo("WPR-BLD-22", "와이퍼 블레이드 22인치", "외장·기타", false));
        assertThat(requests).containsExactly("/api/v1/items?page=0&size=100", "/api/v1/items?page=1&size=100");
        assertThat(authorizations).containsOnly(TOKEN);
    }

    @Test
    @DisplayName("Item이 401이면 401 UNAUTHORIZED")
    void unauthorized() {
        respond(401, page -> "{\"success\": false}");

        assertThatThrownBy(() -> client().findAll())
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("Item 오류 응답, 연결 실패, 형식이 다른 응답은 503 ITEM_SERVICE_UNAVAILABLE")
    void unavailable() {
        respond(500, page -> "{}");
        assertUnavailable(client());

        respond(200, page -> "{\"success\": true, \"data\": null}");  // 200이지만 목록이 없다
        assertUnavailable(client());

        server.stop(0);  // 서버를 내리면 연결 실패
        assertUnavailable(client());
    }

    @Test
    @DisplayName("200이어도 목록에 null 원소가 있거나 필수값(sku, 부품명, 활성 여부)이 빠지면 503 ITEM_SERVICE_UNAVAILABLE")
    void invalidRows() {
        String[] invalidItems = {
                "null",                                                                   // 원소가 null
                "{\"id\": 1, \"name\": \"오일필터\", \"category\": \"엔진/필터\", \"active\": true}",        // sku 없음
                "{\"id\": 1, \"sku\": \" \", \"name\": \"오일필터\", \"category\": \"엔진/필터\", \"active\": true}",  // sku 공백
                "{\"id\": 1, \"sku\": \"OIL-FLT-001\", \"category\": \"엔진/필터\", \"active\": true}",     // 부품명 없음
                "{\"id\": 1, \"sku\": \"OIL-FLT-001\", \"name\": null, \"category\": \"엔진/필터\", \"active\": true}", // 부품명 null
                "{\"id\": 1, \"sku\": \"OIL-FLT-001\", \"name\": \"오일필터\", \"category\": \"엔진/필터\"}"        // 활성 여부 없음
        };
        for (String invalidItem : invalidItems) {
            respond(200, page -> itemPage(invalidItem, 1));
            assertUnavailable(client());
        }
    }

    @Test
    @DisplayName("품번 하나 조회: skus에 그 품번만 넘겨 요청 1번. /, + 도 인코딩하고 active는 보내지 않는다(비활성도 조회)")
    void findBySku() {
        respond(200, page -> itemPage("""
                {"id": 3, "sku": "TEST-A/B+C", "name": "슬래시 부품", "category": "기타", "unit": "EA", "active": false}
                """, 1));

        assertThat(client().findBySku("TEST-A/B+C"))
                .contains(new ItemInfo("TEST-A/B+C", "슬래시 부품", "기타", false));
        assertThat(requests).containsExactly("/api/v1/items?skus=TEST-A%2FB%2BC");  // 페이지를 돌지 않고 1번
        assertThat(authorizations).containsExactly(TOKEN);
    }

    @Test
    @DisplayName("품번 하나 조회: Item에 없으면 빈 Optional, 원소에 필수값이 빠지면 503")
    void findBySkuEmptyOrInvalid() {
        respond(200, page -> itemPage("", 1));  // content: []
        assertThat(client().findBySku("TEST-NONE")).isEmpty();

        respond(200, page -> itemPage("""
                {"id": 3, "sku": "TEST-A", "category": "기타", "active": true}
                """, 1));  // 부품명 없음
        assertThatThrownBy(() -> client().findBySku("TEST-A"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
    }


    @Test
    @DisplayName("활성 부품 수: active=true, size=1로 요청 1번만 보내고 totalElements를 쓴다 (0개면 0)")
    void countActive() {
        respond(200, page -> countPage("100"));
        assertThat(client().countActive()).isEqualTo(100);
        assertThat(requests).containsExactly("/api/v1/items?active=true&page=0&size=1");  // 페이지를 돌지 않고 1번
        assertThat(authorizations).containsExactly(TOKEN);

        respond(200, page -> countPage("0"));
        assertThat(client().countActive()).isZero();
    }

    @Test
    @DisplayName("활성 부품 수: totalElements가 없거나 음수, Item 오류는 503, Item 401은 401")
    void countActiveErrors() {
        for (String invalid : List.of("null", "-1")) {
            respond(200, page -> countPage(invalid));
            assertThatThrownBy(() -> client().countActive())
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        respond(500, page -> "{}");
        assertThatThrownBy(() -> client().countActive())
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ITEM_SERVICE_UNAVAILABLE);

        respond(401, page -> "{\"success\": false}");
        assertThatThrownBy(() -> client().countActive())
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }


    // ===== 도우미 =====

    private HttpItemClient client() {
        return new HttpItemClient(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static void assertUnavailable(HttpItemClient client) {
        assertThatThrownBy(client::findAll)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
    }

    // 가짜 Item 서버가 돌려줄 응답을 정한다
    private void respond(int status, Function<String, String> bodyByPage) {
        responseStatus = status;
        responseBody = bodyByPage;
    }

    // 활성 부품 수 요청(size=1)의 응답. totalElements만 바꾼다
    private static String countPage(String totalElements) {
        return """
                {"success": true, "data": {"content": [{"id": 1, "sku": "OIL-FLT-001", "name": "오일필터", "category": "엔진/필터", "unit": "EA", "active": true}],
                 "page": 0, "size": 1, "totalElements": %s, "totalPages": 100}, "error": null}
                """.formatted(totalElements);
    }

    // Item 목록 응답 형식: {success, data: {content, page, size, totalElements, totalPages}, error}
    private static String itemPage(String item, int totalPages) {
        return """
                {"success": true, "data": {"content": [%s], "page": 0, "size": 100, "totalElements": 2, "totalPages": %d}, "error": null}
                """.formatted(item, totalPages);
    }
}
