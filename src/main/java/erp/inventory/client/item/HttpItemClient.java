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

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/*
 * Item 서비스의 부품 목록 API 호출: GET /api/v1/items?page=0&size=100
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
            result = fetchPage(page, authorization);
            for (ItemRow row : result.content()) {
                items.add(toItemInfo(row));
            }
            page++;
        } while (page < result.totalPages());
        return items;
    }

    // Item이 401이면 401, 그 밖의 오류, 타임아웃, 연결 실패는 503
    private ItemPage fetchPage(int page, String authorization) {
        try {
            ItemListResponse response = restClient.get()
                    .uri(uri -> uri.path("/api/v1/items")
                            .queryParam("page", page)
                            .queryParam("size", PAGE_SIZE)
                            .build())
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

    // Item 응답에서 필요한 필드만 읽는다 ({success, data: {content: [...], totalPages}, error})
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemListResponse(ItemPage data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemPage(List<ItemRow> content, int totalPages) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ItemRow(String sku, String name, String category, Boolean active) {  // Boolean: 값이 빠졌는지(null) 알 수 있게
    }
}
