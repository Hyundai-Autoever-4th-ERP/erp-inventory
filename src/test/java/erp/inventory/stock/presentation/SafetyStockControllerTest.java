package erp.inventory.stock.presentation;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 안전재고 설정 API(S4) 테스트.
 * 테스트 전용 창고(WH-HQ-911, 비활성 WH-HQ-912)에 재고 행을 SQL로 넣는다.
 *   WH-HQ-911 / TEST-SAFE-A: 현재고 10, 예약 4, 안전재고 5 -> 정상(OK)
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
class SafetyStockControllerTest {

    private static final String URL = "/api/inventory/stocks/safety-stock";
    private static final String HQ = "WH-HQ-911";
    private static final String INACTIVE = "WH-HQ-912";
    private static final String PART = "TEST-SAFE-A";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    // 재고 목록(S1) 확인용: 실제 Item 서비스 대신 가짜 부품 목록 (안전재고 설정 자체는 Item을 부르지 않는다)
    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        warehouseRepository.save(Warehouse.create(HQ, "안전재고 테스트 본사", WarehouseType.HQ, "서울", null));
        Warehouse inactive = Warehouse.create(INACTIVE, "안전재고 테스트 비활성", WarehouseType.HQ, "서울", null);
        inactive.deactivate();
        warehouseRepository.save(inactive);
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 먼저 DB에 반영

        insertStock(HQ, PART, 10, 4, 5);
        insertStock(INACTIVE, PART, 3, 0, 0);
    }

    @Test
    @DisplayName("안전재고를 바꾸면 이전 값, 바꾼 값과 바뀐 기준의 상태가 내려오고 DB에 반영된다")
    void setSafetyStock() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, HQ, PART, "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.sku").value(PART))
                .andExpect(jsonPath("$.data.previousSafetyStock").value(5))
                .andExpect(jsonPath("$.data.safetyStock").value(20))
                .andExpect(jsonPath("$.data.currentStock").value(10))     // 수량은 그대로
                .andExpect(jsonPath("$.data.reservedStock").value(4))
                .andExpect(jsonPath("$.data.availableStock").value(6))
                .andExpect(jsonPath("$.data.status").value("WARN"));      // 10 < 20 -> 부족
        assertThat(safetyStock(HQ, PART)).isEqualTo(20);
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
    }

    @Test
    @DisplayName("상태는 바꾼 안전재고로 다시 계산된다: 과잉(3배 초과), 미설정(0)은 정상")
    void statusFollowsNewSafetyStock() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, HQ, PART, "3")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OVER"));    // 10 > 3 x 3
        setSafetyStock(Role.HQ_MANAGER, HQ, PART, "0")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.previousSafetyStock").value(3))
                .andExpect(jsonPath("$.data.status").value("OK"));      // 0 = 미설정
    }

    @Test
    @DisplayName("바꾼 안전재고가 재고 목록(S1)의 상태에도 반영된다 (부족 필터에 나온다)")
    void listReflectsNewSafetyStock() throws Exception {
        given(itemClient.findAll()).willReturn(List.of(new ItemInfo(PART, "안전재고 테스트 부품", "기타", true)));
        setSafetyStock(Role.HQ_STAFF, HQ, PART, "11").andExpect(status().isOk());
        entityManager.flush();

        mockMvc.perform(get("/api/inventory/stocks?warehouseCodes=" + HQ + "&status=WARN")
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].safetyStock").value(11));
    }

    @Test
    @DisplayName("같은 값으로 다시 보내도 200 (PUT은 여러 번 보내도 결과가 같다)")
    void sameValueIsOk() throws Exception {
        setSafetyStock(Role.ADMIN, HQ, PART, "5")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.previousSafetyStock").value(5))
                .andExpect(jsonPath("$.data.safetyStock").value(5));
    }

    @Test
    @DisplayName("최댓값 1000000까지 설정할 수 있다")
    void maxValue() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, HQ, PART, "1000000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.safetyStock").value(1000000));
    }

    @Test
    @DisplayName("본사 역할(ADMIN, HQ_MANAGER, HQ_STAFF)만 가능: 지점 역할은 403, 토큰 없으면 401")
    void permission() throws Exception {
        for (Role role : new Role[]{Role.BRANCH_MANAGER, Role.BRANCH_STAFF}) {
            mockMvc.perform(put(URL)
                            .header(HttpHeaders.AUTHORIZATION, token(role, "WH-BR-001"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(HQ, PART, "20")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(body(HQ, PART, "20")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        assertThat(safetyStock(HQ, PART)).isEqualTo(5);
    }

    @Test
    @DisplayName("그 창고에 그 부품의 재고 행이 없거나 없는 창고면 404 STOCK_NOT_FOUND")
    void stockNotFound() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, HQ, "TEST-SAFE-NONE", "10")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
        setSafetyStock(Role.HQ_MANAGER, "WH-NO-SUCH", PART, "10")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));

        // 없는 조합에 행을 새로 만들지 않는다
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE sku = 'TEST-SAFE-NONE'", Integer.class);
        assertThat(rows).isZero();
    }

    @Test
    @DisplayName("비활성 창고의 재고는 400 INVALID_SAFETY_STOCK_WAREHOUSE, 값은 그대로")
    void inactiveWarehouse() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, INACTIVE, PART, "10")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SAFETY_STOCK_WAREHOUSE"));
        assertThat(safetyStock(INACTIVE, PART)).isZero();
    }

    @Test
    @DisplayName("잘못된 본문은 400 INVALID_INPUT_VALUE, 값은 그대로")
    void invalidRequest() throws Exception {
        String[] bodies = {
                body(HQ, PART, "-1"),                 // 음수
                body(HQ, PART, "1000001"),            // 최대 초과
                body(HQ, PART, "1.5"),                // 소수
                body(HQ, PART, "null"),               // 안전재고 없음
                body(HQ, PART, "\"10\"") + "x",       // JSON 형식 오류
                body(" ", PART, "10"),                // 창고 공백
                body(HQ, "", "10"),                   // 부품 없음
                "{}",                                 // 전부 없음
        };
        for (String body : bodies) {
            mockMvc.perform(put(URL)
                            .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_MANAGER, "HQ"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        assertThat(safetyStock(HQ, PART)).isEqualTo(5);
    }

    @Test
    @DisplayName("품번 끝 공백만 다른 두 행이 있으면 요청한 품번과 정확히 같은 행만 바뀐다 (리뷰: PART 를 보내면 PART가 바뀜)")
    void exactSkuMatch() throws Exception {
        insertStock(HQ, PART + " ", 7, 0, 0);   // 입고는 끝 공백까지 그대로 저장한다

        setSafetyStock(Role.HQ_MANAGER, HQ, PART + " ", "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value(PART + " "))
                .andExpect(jsonPath("$.data.previousSafetyStock").value(0))
                .andExpect(jsonPath("$.data.currentStock").value(7));
        assertThat(safetyStock(HQ, PART + " ")).isEqualTo(20);
        assertThat(safetyStock(HQ, PART)).isEqualTo(5);           // 공백 없는 행은 그대로

        setSafetyStock(Role.HQ_MANAGER, HQ, PART, "9").andExpect(status().isOk());
        assertThat(safetyStock(HQ, PART)).isEqualTo(9);
        assertThat(safetyStock(HQ, PART + " ")).isEqualTo(20);   // 반대로 보내도 선택한 행만
    }

    @Test
    @DisplayName("창고 코드 끝 공백만 다른 두 창고가 있으면 요청한 창고와 정확히 같은 행만 바뀐다")
    void exactWarehouseCodeMatch() throws Exception {
        String spacedHq = HQ + " ";   // 창고 등록도 끝 공백까지 그대로 저장한다
        warehouseRepository.saveAndFlush(Warehouse.create(spacedHq, "공백 창고", WarehouseType.HQ, "서울", null));
        insertStock(spacedHq, PART, 3, 0, 0);

        setSafetyStock(Role.HQ_MANAGER, spacedHq, PART, "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCode").value(spacedHq));
        assertThat(safetyStock(spacedHq, PART)).isEqualTo(20);
        assertThat(safetyStock(HQ, PART)).isEqualTo(5);
    }

    @Test
    @DisplayName("공백을 지워 주지 않는다: 앞뒤 공백을 붙여 보내면 그런 행이 없어 404, 값은 그대로")
    void doesNotStripCodes() throws Exception {
        setSafetyStock(Role.HQ_MANAGER, " " + HQ, PART, "8")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
        setSafetyStock(Role.HQ_MANAGER, HQ, PART + " ", "8")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
        assertThat(safetyStock(HQ, PART)).isEqualTo(5);
    }

    // ===== 도우미 =====

    private ResultActions setSafetyStock(Role role, String warehouseCode, String sku, String safetyStock)
            throws Exception {
        return mockMvc.perform(put(URL)
                .header(HttpHeaders.AUTHORIZATION, token(role, "HQ"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(warehouseCode, sku, safetyStock)));
    }

    // 안전재고는 JSON 값 그대로 넣는다 (1.5, null 같은 잘못된 값을 보내기 위해)
    private static String body(String warehouseCode, String sku, String safetyStock) {
        return """
                {"warehouseCode": "%s", "sku": "%s", "safetyStock": %s}
                """.formatted(warehouseCode, sku, safetyStock);
    }

    // 테스트용 토큰 (서명은 검증하지 않으므로 아무 문자열). 지점 사용자는 tenancyCode가 자기 창고 코드
    private static String token(Role role, String tenancyCode) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS384\"}".getBytes(StandardCharsets.UTF_8));
        String tenancyType = tenancyCode.equals("HQ") ? "HQ" : "BRANCH";
        String payloadJson = """
                {"sub": "TEST001", "name": "테스터", "role": "%s", "tenancyType": "%s", "tenancyCode": "%s"}
                """.formatted(role.name(), tenancyType, tenancyCode);
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".signature";
    }

    private void insertStock(String warehouseCode, String sku, int current, int reserved, int safety) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, ?, ?)
                """, sku, warehouseCode, current, reserved, safety);
    }

    // JPA가 아직 DB에 쓰지 않은 변경을 먼저 반영(flush)한 뒤 SQL로 읽는다
    private int safetyStock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT safety_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouseCode, sku);
    }

    private int currentStock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouseCode, sku);
    }
}
