package erp.inventory.warehouse.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import erp.inventory.global.auth.Role;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

/*
 * 창고 API를 HTTP 요청/응답 수준에서 검증한다.
 */
@SpringBootTest
@Transactional  // 각 테스트가 끝나면 롤백 -> 등록 테스트가 실제 DB에 창고를 남기지 않는다.
class WarehouseControllerTest {

    @Autowired
    private WebApplicationContext context;

    // 진짜 레포지토리를 감싼 "스파이": 평소엔 실제처럼 동작하고, 지정한 메서드만 결과를 바꿀 수 있다.
    @MockitoSpyBean
    private WarehouseRepository warehouseRepository;

    // 테스트 데이터를 SQL로 바꾸기 위해 사용 (테스트 트랜잭션 안에서 실행 -> 끝나면 롤백)
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    // 각 테스트 전에 스프링 컨텍스트로 MockMvc(가짜 HTTP 클라이언트)를 만든다.
    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    @DisplayName("판매 승인 시 활성 지점과 공급 본사가 모두 유효한 경우에만 본사 코드를 반환한다")
    void supplyWarehouse() throws Exception {
        String url = "/internal/inventory/supply-warehouse";
        mockMvc.perform(get(url).param("branchCode", "WH-BR-001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("WH-HQ-001"));
        mockMvc.perform(get(url).param("branchCode", "WH-HQ-001")).andExpect(status().isNotFound());
        jdbcTemplate.update("UPDATE warehouses SET active = false WHERE code = 'WH-HQ-001'");
        mockMvc.perform(get(url).param("branchCode", "WH-BR-001"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
        jdbcTemplate.update("UPDATE warehouses SET active = true WHERE code = 'WH-HQ-001'");
        jdbcTemplate.update("UPDATE warehouses SET active = false WHERE code = 'WH-BR-001'");
        mockMvc.perform(get(url).param("branchCode", "WH-BR-001")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /api/inventory/warehouses 요청 시 창고 목록을 JSON 배열로 응답한다")
    void getWarehouses() throws Exception {
        mockMvc.perform(get("/api/inventory/warehouses"))                // GET 요청 보내기
                .andExpect(status().isOk())                                         // 200 OK
                .andExpect(jsonPath("$.data").isArray())                       // 응답이 배열 [ ... ]
                .andExpect(jsonPath("$.data[*].code", hasItem("WH-HQ-001")))   // 코드 중에 WH-HQ-001이 있다
                .andExpect(jsonPath("$.data[0].type").exists());               // 첫 항목에 type 필드가 있다
    }

    @Test
    @DisplayName("GET /api/inventory/warehouses/{warehouseId} 요청 시 창고 상세를 응답한다")
    void getWarehouse() throws Exception {
        // id는 환경마다 다르므로 코드로 실제 id를 찾아서 쓴다.
        Warehouse hq = warehouseRepository.findAllByOrderByCodeAsc().stream()
                .filter(warehouse -> warehouse.getCode().equals("WH-HQ-001"))
                .findFirst()
                .orElseThrow();

        mockMvc.perform(get("/api/inventory/warehouses/{warehouseId}", hq.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(hq.getId()))
                .andExpect(jsonPath("$.data.code").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.type").value("HQ"));
    }

    @Test
    @DisplayName("숫자가 아닌 창고 ID로 조회하면 400과 에러 코드를 응답한다")
    void getWarehouseInvalidId() throws Exception {
        mockMvc.perform(get("/api/inventory/warehouses/{warehouseId}", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_TYPE_VALUE"))
                .andExpect(jsonPath("$.error.message").value("요청 값의 형식이 올바르지 않습니다."));
    }

    @Test
    @DisplayName("존재하지 않는 창고를 조회하면 404와 에러 코드를 응답한다")
    void getWarehouseNotFound() throws Exception {
        // Long 최댓값: 실제로 존재할 리 없는 id
        mockMvc.perform(get("/api/inventory/warehouses/{warehouseId}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value("창고를 찾을 수 없습니다."));
    }

    // ===== W2. 창고 목록 검색, 정렬 (창고 관리 화면) =====

    // 목록 응답에서 필드 하나만 뽑아 리스트로 (정렬 순서 비교용)
    private List<Object> listField(String query, String field) throws Exception {
        String body = mockMvc.perform(get("/api/inventory/warehouses?" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.data[*]." + field);
    }

    @Test
    @DisplayName("조건 없이 조회하면 비활성 창고를 포함한 전체 창고를 코드 순으로 응답한다 (기존 호출 호환)")
    void getWarehousesWithoutConditions() throws Exception {
        long total = warehouseRepository.count();
        List<Object> codes = listField("", "code");

        assertThat(codes).hasSize((int) total).contains("WH-BR-016");  // 비활성 창고도 포함
        List<Object> sorted = new ArrayList<>(codes);
        sorted.sort(Comparator.comparing(Object::toString));
        assertThat(codes).isEqualTo(sorted);
    }

    @Test
    @DisplayName("keyword는 창고명 또는 코드의 일부와 대소문자 없이 맞는 창고만 응답한다")
    void getWarehousesByKeyword() throws Exception {
        mockMvc.perform(get("/api/inventory/warehouses").param("keyword", "중랑"))  // 창고명 일부
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].code").value("WH-BR-016"));

        mockMvc.perform(get("/api/inventory/warehouses").param("keyword", "Wh-Hq-00"))  // 코드 일부, 대소문자 섞어서
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].type", everyItem(is("HQ"))))
                .andExpect(jsonPath("$.data[*].code", hasItem("WH-HQ-001")));
    }

    @Test
    @DisplayName("type, active를 보내면 그 유형, 활성 여부의 창고만 응답한다")
    void getWarehousesByTypeAndActive() throws Exception {
        mockMvc.perform(get("/api/inventory/warehouses").param("type", "HQ"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].type", everyItem(is("HQ"))))
                .andExpect(jsonPath("$.data[*].code", hasItem("WH-HQ-001")));

        mockMvc.perform(get("/api/inventory/warehouses").param("active", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].active", everyItem(is(false))))
                .andExpect(jsonPath("$.data[*].code", hasItem("WH-BR-016")));

        mockMvc.perform(get("/api/inventory/warehouses").param("type", "BRANCH").param("active", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].type", everyItem(is("BRANCH"))))
                .andExpect(jsonPath("$.data[*].active", everyItem(is(true))))
                .andExpect(jsonPath("$.data[*].code", not(hasItem("WH-BR-016"))));
    }

    @Test
    @DisplayName("sort=NAME&direction=DESC면 창고명 내림차순으로 응답한다")
    void getWarehousesSortedByNameDesc() throws Exception {
        List<Object> names = listField("sort=NAME&direction=DESC", "name");

        List<Object> expected = new ArrayList<>(names);
        expected.sort(Comparator.comparing(Object::toString).reversed());
        assertThat(names).isEqualTo(expected);
    }

    @Test
    @DisplayName("같은 값끼리는 정렬 방향과 상관없이 창고 코드 오름차순이다")
    void getWarehousesTieOrder() throws Exception {
        // 유형 내림차순: 지점(BRANCH) 먼저, 본사(HQ) 나중. 각 묶음 안은 코드 오름차순
        List<Object> codes = listField("sort=TYPE&direction=DESC", "code");
        List<Object> types = listField("sort=TYPE&direction=DESC", "type");

        int firstHq = types.indexOf("HQ");
        assertThat(types.subList(0, firstHq)).containsOnly("BRANCH");
        assertThat(types.subList(firstHq, types.size())).containsOnly("HQ");
        for (List<Object> group : List.of(codes.subList(0, firstHq), codes.subList(firstHq, codes.size()))) {
            List<Object> sorted = new ArrayList<>(group);
            sorted.sort(Comparator.comparing(Object::toString));
            assertThat(group).isEqualTo(sorted);
        }
    }

    @Test
    @DisplayName("소속 지점(공급 창고) 정렬에서 값이 없는 본사는 방향과 상관없이 맨 뒤다")
    void getWarehousesSortedBySupplyWarehouse() throws Exception {
        for (String direction : List.of("ASC", "DESC")) {
            List<Object> types = listField("sort=SUPPLY_WAREHOUSE&direction=" + direction, "type");
            int firstHq = types.indexOf("HQ");
            assertThat(types.subList(firstHq, types.size())).as(direction).containsOnly("HQ");
            assertThat(types.subList(0, firstHq)).as(direction).containsOnly("BRANCH");
        }
    }

    @Test
    @DisplayName("없는 유형(DEALER), 50자를 넘는 keyword, 불리언이 아닌 active는 400")
    void getWarehousesInvalidConditions() throws Exception {
        mockMvc.perform(get("/api/inventory/warehouses").param("type", "DEALER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        mockMvc.perform(get("/api/inventory/warehouses").param("keyword", "가".repeat(51)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        mockMvc.perform(get("/api/inventory/warehouses").param("active", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    // ===== W1. 창고 등록 =====

    // 정상 지점 창고 등록 요청. 테스트마다 일부만 바꿔서 재사용한다.
    private static final String BRANCH_REQUEST = """
            {"code": "WH-BR-901", "name": "테스트 지점", "type": "BRANCH",
             "address": "서울", "supplyWarehouseCode": "WH-HQ-001"}
            """;

    // 테스트용 토큰 생성 (서명은 검증하지 않으므로 아무 문자열)
    private static String token(Role role) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS384\"}".getBytes(StandardCharsets.UTF_8));
        String payloadJson = """
                {"sub": "TEST001", "name": "테스터", "role": "%s",
                 "tenancyType": "HQ", "tenancyCode": "HQ"}
                """.formatted(role.name());
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".signature";
    }

    // 등록 요청 보내기. role이 null이면 토큰 없이 보낸다.
    private ResultActions createWarehouse(Role role, String body) throws Exception {
        var request = post("/api/inventory/warehouses")
                .contentType(MediaType.APPLICATION_JSON)  // 본문이 JSON임을 알림
                .content(body);
        if (role != null) {
            request.header(HttpHeaders.AUTHORIZATION, token(role));
        }
        return mockMvc.perform(request);
    }

    @Test
    @DisplayName("HQ_MANAGER가 지점 창고를 등록하면 201과 활성 상태의 창고 정보를 응답한다")
    void createWarehouse() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").exists())  // DB가 만든 id
                .andExpect(jsonPath("$.data.code").value("WH-BR-901"))
                .andExpect(jsonPath("$.data.supplyWarehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.active").value(true));  // 항상 활성으로 시작
    }

    @Test
    @DisplayName("토큰 없이 등록하면 401")
    void createWarehouseWithoutToken() throws Exception {
        createWarehouse(null, BRANCH_REQUEST)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("ADMIN도 창고를 등록할 수 있다 (201)")
    void createWarehouseByAdmin() throws Exception {
        createWarehouse(Role.ADMIN, BRANCH_REQUEST)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("WH-BR-901"));
    }

    @Test
    @DisplayName("창고 코드에 영문, 숫자, 하이픈 외의 문자(공백, 한글, 밑줄)가 있으면 400")
    void createWarehouseInvalidCode() throws Exception {
        for (String code : List.of("WH-BR-901 ", " WH-BR-901", "WH BR 901", "창고901", "WH_BR_901")) {
            createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-BR-901", code))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Test
    @DisplayName("창고명은 50자, 주소는 200자까지 되고 넘으면 400")
    void createWarehouseLengthLimits() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("테스트 지점", "가".repeat(51)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("\"서울\"", "\"" + "가".repeat(201) + "\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));

        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST
                        .replace("테스트 지점", "가".repeat(50))
                        .replace("\"서울\"", "\"" + "가".repeat(200) + "\""))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("ADMIN, HQ_MANAGER가 아니면 403")
    void createWarehouseForbidden() throws Exception {
        createWarehouse(Role.BRANCH_STAFF, BRANCH_REQUEST)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("이미 있는 코드로 등록하면 400 (화면은 코드 입력 칸 아래에 에러 표시)")
    void createWarehouseDuplicateCode() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-BR-901", "WH-BR-001"))  // 시드 데이터에 있는 코드
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_WAREHOUSE_CODE"));
    }

    @Test
    @DisplayName("이름이 공백이면 400")
    void createWarehouseBlankName() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("테스트 지점", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("지점 창고인데 공급 창고가 없으면 400")
    void createBranchWithoutSupplyWarehouse() throws Exception {
        String body = """
                {"code": "WH-BR-901", "name": "테스트 지점",
                 "type": "BRANCH", "address": "서울"}
                """;
        createWarehouse(Role.HQ_MANAGER, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SUPPLY_WAREHOUSE"));
    }

    @Test
    @DisplayName("공급 창고가 본사가 아니면 400")
    void createBranchWithBranchSupplyWarehouse() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-HQ-001", "WH-BR-001"))  // 지점을 공급 창고로 지정
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SUPPLY_WAREHOUSE"));
    }

    @Test
    @DisplayName("중복 검사를 통과했더라도 저장 시 코드가 중복되면 400")
    void createWarehouseDuplicateCodeOnSave() throws Exception {
        // 동시 요청 상황 재현: 중복 검사(existsByCode)는 "없음"이라고 거짓으로 답하게 만든다.
        // -> 실제 저장 단계에서 DB 유니크 제약에 걸린다. (WH-BR-001은 시드 데이터에 이미 있음)
        doReturn(false).when(warehouseRepository).existsByCode("WH-BR-001");

        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-BR-901", "WH-BR-001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_WAREHOUSE_CODE"));
    }

    // ===== W4. 창고 수정, 비활성화 =====

    // 창고 id는 환경마다 다르므로 코드로 찾는다.
    private Long idOf(String code) {
        return warehouseRepository.findByCode(code).orElseThrow().getId();
    }

    // 수정 요청 보내기. role이 null이면 토큰 없이 보낸다.
    private ResultActions updateWarehouse(Role role, Object warehouseId, String body) throws Exception {
        var request = patch("/api/inventory/warehouses/{warehouseId}", warehouseId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (role != null) {
            request.header(HttpHeaders.AUTHORIZATION, token(role));
        }
        return mockMvc.perform(request);
    }

    @Test
    @DisplayName("이름만 보내면 이름만 바뀌고 나머지는 그대로다")
    void updateWarehouseName() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"name": "바뀐 이름"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("바뀐 이름"))
                .andExpect(jsonPath("$.data.code").value("WH-BR-001"))                 // 코드는 그대로
                .andExpect(jsonPath("$.data.supplyWarehouseCode").value("WH-HQ-001"))  // 공급 창고 그대로
                .andExpect(jsonPath("$.data.active").value(true));                     // 활성 상태 그대로
    }

    @Test
    @DisplayName("지점 창고를 비활성화하면 200과 active=false")
    void deactivateBranchWarehouse() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"active": false}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    @DisplayName("비활성 지점 창고를 다시 활성화하면 200과 active=true")
    void reactivateBranchWarehouse() throws Exception {
        // WH-BR-016은 시드 데이터에서 비활성 상태
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-016"), """
                {"active": true}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(true));
    }

    @Test
    @DisplayName("활성 지점에 공급 중인 본사 창고를 비활성화하면 409")
    void deactivateHqWarehouseInUse() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-HQ-001"), """
                {"active": false}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_IN_USE"));
    }

    @Test
    @DisplayName("마지막 활성 본사 창고는 비활성화할 수 없다 (409)")
    void deactivateLastActiveHqWarehouse() throws Exception {
        // WH-HQ-001만 활성으로 남긴다 (지점도 모두 비활성 -> 공급 중 검사(WAREHOUSE_IN_USE)는 통과)
        jdbcTemplate.update("update warehouses set active = false where code <> 'WH-HQ-001'");

        updateWarehouse(Role.HQ_MANAGER, idOf("WH-HQ-001"), """
                {"active": false}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("LAST_ACTIVE_HQ_WAREHOUSE"));
        assertThat(warehouseRepository.findByCode("WH-HQ-001").orElseThrow().isActive()).isTrue();
    }

    @Test
    @DisplayName("다른 활성 본사 창고가 있으면 공급 중이 아닌 본사 창고는 비활성화할 수 있다")
    void deactivateHqWarehouseWhenAnotherActive() throws Exception {
        // 활성 본사를 WH-HQ-001, WH-HQ-002 두 곳만 남기고, 지점은 모두 비활성
        jdbcTemplate.update("update warehouses set active = false where code not in ('WH-HQ-001', 'WH-HQ-002')");

        updateWarehouse(Role.HQ_MANAGER, idOf("WH-HQ-002"), """
                {"active": false}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    @DisplayName("활성 본사가 하나도 없을 때 이미 비활성인 본사 창고에 비활성화를 보내도 200 (변경 없음)")
    void deactivateAlreadyInactiveHqWarehouse() throws Exception {
        jdbcTemplate.update("update warehouses set active = false");  // 모든 창고 비활성

        updateWarehouse(Role.HQ_MANAGER, idOf("WH-HQ-002"), """
                {"active": false}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    @DisplayName("ADMIN도 창고를 수정할 수 있다 (200)")
    void updateWarehouseByAdmin() throws Exception {
        updateWarehouse(Role.ADMIN, idOf("WH-BR-001"), """
                {"name": "바뀐 이름"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("바뀐 이름"));
    }

    @Test
    @DisplayName("수정할 때도 창고명 50자, 주소 200자를 넘으면 400")
    void updateWarehouseLengthLimits() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"name": "%s"}
                """.formatted("가".repeat(51)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"address": "%s"}
                """.formatted("가".repeat(201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("여러 줄 주소로 등록한 창고는 같은 주소를 그대로 보내 수정해도 된다")
    void multiLineAddressOnCreateAndUpdate() throws Exception {
        String address = "서울시 중구\\n2층";  // JSON 문자열 안의 \n = 줄바꿈 (화면의 textarea 입력)
        String id = JsonPath.read(createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("\"서울\"", "\"" + address + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.address").value("서울시 중구\n2층"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id").toString();

        updateWarehouse(Role.HQ_MANAGER, id, """
                {"name": "바뀐 이름", "address": "%s"}
                """.formatted(address))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("바뀐 이름"))
                .andExpect(jsonPath("$.data.address").value("서울시 중구\n2층"));
    }

    @Test
    @DisplayName("공백만 있는 주소는 등록과 수정 모두 400 (줄바꿈, 전각 공백만 있어도)")
    void blankAddressOnCreateAndUpdate() throws Exception {
        // JSON 문자열 안의 표기: \n = 줄바꿈, \t = 탭, \u3000 = 전각 공백
        for (String blank : List.of("   ", " \\n ", "\\t\\n", "\\u3000")) {
            createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("\"서울\"", "\"" + blank + "\""))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
            updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                    {"address": "%s"}
                    """.formatted(blank))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Test
    @DisplayName("공급 창고를 다른 본사 창고로 바꾸면 200")
    void changeSupplyWarehouse() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"supplyWarehouseCode": "WH-HQ-002"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supplyWarehouseCode").value("WH-HQ-002"));
    }

    @Test
    @DisplayName("공급 창고를 지점 창고로 바꾸면 400")
    void changeSupplyWarehouseToBranch() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"supplyWarehouseCode": "WH-BR-002"}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SUPPLY_WAREHOUSE"));
    }

    @Test
    @DisplayName("이름을 공백으로 보내면 400")
    void updateWarehouseBlankName() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, idOf("WH-BR-001"), """
                {"name": "  "}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("존재하지 않는 창고를 수정하면 404")
    void updateWarehouseNotFound() throws Exception {
        updateWarehouse(Role.HQ_MANAGER, Long.MAX_VALUE, """
                {"name": "바뀐 이름"}
                """)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    @Test
    @DisplayName("ADMIN, HQ_MANAGER가 아니면 수정할 수 없다(403)")
    void updateWarehouseForbidden() throws Exception {
        updateWarehouse(Role.HQ_STAFF, idOf("WH-BR-001"), """
                {"name": "바뀐 이름"}
                """)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }
}
