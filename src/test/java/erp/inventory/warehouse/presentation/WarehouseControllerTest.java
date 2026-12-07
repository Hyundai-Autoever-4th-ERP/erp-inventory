package erp.inventory.warehouse.presentation;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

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

    private MockMvc mockMvc;

    // 각 테스트 전에 스프링 컨텍스트로 MockMvc(가짜 HTTP 클라이언트)를 만든다.
    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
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
    @DisplayName("HQ_MANAGER가 아니면 403")
    void createWarehouseForbidden() throws Exception {
        createWarehouse(Role.BRANCH_STAFF, BRANCH_REQUEST)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("이미 있는 코드로 등록하면 409")
    void createWarehouseDuplicateCode() throws Exception {
        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-BR-901", "WH-BR-001"))  // 시드 데이터에 있는 코드
                .andExpect(status().isConflict())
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
    @DisplayName("중복 검사를 통과했더라도 저장 시 코드가 중복되면 409")
    void createWarehouseDuplicateCodeOnSave() throws Exception {
        // 동시 요청 상황 재현: 중복 검사(existsByCode)는 "없음"이라고 거짓으로 답하게 만든다.
        // -> 실제 저장 단계에서 DB 유니크 제약에 걸린다. (WH-BR-001은 시드 데이터에 이미 있음)
        doReturn(false).when(warehouseRepository).existsByCode("WH-BR-001");

        createWarehouse(Role.HQ_MANAGER, BRANCH_REQUEST.replace("WH-BR-901", "WH-BR-001"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_WAREHOUSE_CODE"));
    }
}
