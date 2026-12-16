package erp.inventory.client.item;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/*
 * Item 서비스의 부품 목록 API 호출
 * - 전체: GET /api/v1/items?page=0&size=100 (페이지를 끝까지)
 * - 품번 하나: GET /api/v1/items?skus={sku} (active를 생략해서 비활성 부품도 받는다)
 * - 활성 부품 수: GET /api/v1/items?active=true&page=0&size=1 의 totalElements
 * 로그인 사용자의 토큰(Authorization 헤더)을 그대로 전달한다. Item이 그 토큰으로 사용자를 확인한다.
 * (Sales의 HttpItemClient와 같은 방식)
 */
@Component
@Profile("!local")  // local 프로필이 아닐 때만 (local에서는 FixedItemClient)
public class HttpItemClient implements ItemClient {

    // 연결 3초, 응답 5초를 넘기면 Item 장애로 보고 503
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    // Item 목록의 최대 페이지 크기
    private static final int PAGE_SIZE = 100;

    private static final String ITEMS_PATH = "/api/v1/items";

    private final RestClient restClient;

    public HttpItemClient(RestClient.Builder builder, @Value("${item.base-url}") String baseUrl) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    // 부품이 100개를 넘으면 다음 페이지도 받는다 (totalPages까지)
    @Override
    public List<ItemInfo> findAll() {
        String authorization = currentAuthorization();
        List<ItemInfo> items = new ArrayList<>();
        int page = 0;
        ItemPage result;
        do {
            int currentPage = page;
            result = fetch(uri -> uri.path(ITEMS_PATH)
                    .queryParam("page", currentPage)
                    .queryParam("size", PAGE_SIZE)
                    .build(), authorization);
            for (ItemRow row : result.content()) {
                items.add(toItemInfo(row));
            }
            page++;
        } while (page < result.totalPages());
        return items;
    }

    // Item의 품번 검색(skus)에 그 품번 하나만 넘긴다 -> 요청 1번
    // 품번은 {sku} 변수로 넣는다: 변수 값은 /, +, & 같은 문자까지 인코딩된다 (A/B -> A%2FB)
    // Item은 대소문자까지 같은 품번만 돌려주지만, 한 번 더 같은 품번인지 확인한다
    @Override
    public Optional<ItemInfo> findBySku(String sku) {
        ItemPage result = fetch(uri -> uri.path(ITEMS_PATH)
                .queryParam("skus", "{sku}")
                .build(sku), currentAuthorization());
        List<ItemInfo> items = new ArrayList<>();
        for (ItemRow row : result.content()) {
            items.add(toItemInfo(row));  // 원소 검증은 목록과 같다
        }
        return items.stream().filter(item -> item.sku().equals(sku)).findFirst();
    }

    // 활성 부품 수: 활성만 거른 목록의 전체 건수(totalElements)를 요청 1번으로 받는다
    // 부품 목록은 필요 없으므로 size=1 (Item은 건수를 한 번의 count 쿼리로 센다 -> 한 시점의 값)
    // 목록 전체를 페이지마다 읽어 세면 페이지 사이에 활성 상태가 바뀐 부품이 두 번 세어지거나 빠지고, 페이지 수만큼 느려진다
    @Override
    public long countActive() {
        ItemPage result = fetch(uri -> uri.path(ITEMS_PATH)
                .queryParam("active", true)
                .queryParam("page", 0)
                .queryParam("size", 1)
                .build(), currentAuthorization());
        // 건수가 없거나 음수면 Item 응답 이상 -> 503
        if (result.totalElements() == null || result.totalElements() < 0) {
            throw new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        return result.totalElements();
    }

    // Item이 401이면 401, 그 밖의 오류, 타임아웃, 연결 실패는 503
    private ItemPage fetch(Function<UriBuilder, URI> uriFunction, String authorization) {
        try {
            ItemListResponse response = restClient.get()
                    .uri(uriFunction)
                    .header(HttpHeaders.AUTHORIZATION, authorization)
                    .retrieve()
                    .onStatus(status -> status.value() == 401, (request, res) -> {
                        throw new BusinessException(ErrorCode.UNAUTHORIZED);
                    })
                    .body(ItemListResponse.class);
            if (response == null || response.data() == null || response.data().content() == null) {
                throw new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
            }
            return response.data();
        } catch (RestClientException e) {  // 4xx/5xx 응답, 타임아웃, 연결 실패, 응답 형식 오류
            throw new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
    }

    // 응답 원소 검증 -> ItemInfo. 200이어도 원소가 null이거나 필수값(sku, 부품명, 활성 여부)이 없으면
    // 그대로 쓰면 NPE(500)가 나므로 Item 응답 이상으로 보고 503
    // 분류(category)는 표시용이라 없어도 받는다 (화면은 빈 값)
    private static ItemInfo toItemInfo(ItemRow row) {
        if (row == null || isBlank(row.sku()) || isBlank(row.name()) || row.active() == null) {
            throw new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        return new ItemInfo(row.sku(), row.name(), row.category(), row.active());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    // 지금 처리 중인 요청의 Authorization 헤더 (Gateway를 통과한 로그인 사용자 토큰)
    private String currentAuthorization() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            String authorization = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            if (authorization != null) {
                return authorization;
            }
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }

    // Item 응답에서 필요한 필드만 읽는다 ({success, data: {content: [...], totalElements, totalPages}, error})
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemListResponse(ItemPage data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemPage(List<ItemRow> content, Long totalElements, int totalPages) {  // Long: 값이 빠졌는지(null) 알 수 있게
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemRow(String sku, String name, String category, Boolean active) {  // Boolean: 값이 빠졌는지(null) 알 수 있게
    }
}