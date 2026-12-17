package erp.inventory.stock.presentation;

import com.jayway.jsonpath.JsonPath;
import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 직접 추가, 조정 API(A1) 테스트. 조정 화면(IV-02) 안내서의 유형(증가, 감소, 실사 보정), 검증, 에러 응답을 확인한다.
 * 테스트 전용 창고(WH-HQ-909, WH-BR-909, 비활성 WH-HQ-910)와 테스트 전용 부품으로 검증한다.
 * @Transactional: 서비스의 트랜잭션(TransactionTemplate)도 테스트 트랜잭션에 합류 -> 끝나면 롤백
 */
@SpringBootTest
@Transactional
class AdjustmentControllerTest {

    private static final String URL = "/api/inventory/adjustments";
    private static final String HQ = "WH-HQ-909";
    private static final String BRANCH = "WH-BR-909";
    private static final String INACTIVE = "WH-HQ-910";
    private static final String PART = "TEST-ADJ-A";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        given(itemClient.findBySku(PART)).willReturn(Optional.of(new ItemInfo(PART, "조정 테스트 부품", "기타", true)));
        given(itemClient.findBySku("TEST-ADJ-INACTIVE"))
                .willReturn(Optional.of(new ItemInfo("TEST-ADJ-INACTIVE", "비활성 부품", "기타", false)));
        // 그 밖의 품번은 기본값(빈 Optional) = Item에 없는 부품

        warehouseRepository.save(Warehouse.create(HQ, "조정 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "조정 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        Warehouse inactive = Warehouse.create(INACTIVE, "조정 테스트 비활성", WarehouseType.HQ, "서울", null);
        inactive.deactivate();
        warehouseRepository.save(inactive);
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 먼저 DB에 반영

        insertStock(HQ, PART, 10, 4, 5);  // 현재고 10, 예약 4 -> 가용 6
    }

    @Test
    @DisplayName("증가: 현재고 + 수량. 조정 번호, 사유, 메모, 처리자가 담긴 ADJUST 이력이 남는다")
    void increase() throws Exception {
        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 5, 10, "MISSING_INBOUND", "3월 입고분 누락")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.adjustmentNo").value(matchesPattern("ADJ-\\d{8}-[0-9A-F]{8}")))
                .andExpect(jsonPath("$.data.warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.sku").value(PART))
                .andExpect(jsonPath("$.data.type").value("INCREASE"))
                .andExpect(jsonPath("$.data.reason").value("MISSING_INBOUND"))
                .andExpect(jsonPath("$.data.memo").value("3월 입고분 누락"))
                .andExpect(jsonPath("$.data.previousStock").value(10))
                .andExpect(jsonPath("$.data.quantityChange").value(5))
                .andExpect(jsonPath("$.data.currentStock").value(15))
                .andExpect(jsonPath("$.data.reservedStock").value(4))
                .andExpect(jsonPath("$.data.availableStock").value(11))
                .andExpect(jsonPath("$.data.status").value("OK"))
                .andExpect(jsonPath("$.data.performedBy").value("TEST001"))
                .andExpect(jsonPath("$.data.createdAt").value(endsWith("+09:00")));

        assertThat(currentStock(HQ, PART)).isEqualTo(15);
        Map<String, Object> movement = jdbcTemplate.queryForMap(
                "SELECT * FROM stock_movements WHERE warehouse_code = ? AND sku = ?", HQ, PART);
        assertThat(movement.get("movement_type")).isEqualTo("ADJUST");
        assertThat(movement.get("quantity_change")).isEqualTo(5);
        assertThat(movement.get("reason")).isEqualTo("MISSING_INBOUND");
        assertThat(movement.get("memo")).isEqualTo("3월 입고분 누락");
        assertThat(movement.get("performed_by")).isEqualTo("TEST001");
        assertThat(movement.get("performed_by_name")).isEqualTo("테스터");  // 로그인 토큰의 이름
        assertThat((String) movement.get("reference_no")).startsWith("ADJ-");
    }

    @Test
    @DisplayName("감소: 현재고 - 수량. 메모는 선택 (없으면 null)")
    void decrease() throws Exception {
        adjust(Role.ADMIN, HQ, PART, "DECREASE", 3, 10, "DAMAGED", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.quantityChange").value(-3))
                .andExpect(jsonPath("$.data.currentStock").value(7))
                .andExpect(jsonPath("$.data.memo").doesNotExist());
        assertThat(currentStock(HQ, PART)).isEqualTo(7);
    }

    @Test
    @DisplayName("실사 보정: 입력값이 최종 수량. 변화량은 서버가 계산 (최종 - 현재)")
    void stocktake() throws Exception {
        adjust(Role.HQ_MANAGER, HQ, PART, "STOCKTAKE", 8, 10, "STOCKTAKE", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.previousStock").value(10))
                .andExpect(jsonPath("$.data.quantityChange").value(-2))
                .andExpect(jsonPath("$.data.currentStock").value(8));

        adjust(Role.HQ_MANAGER, HQ, PART, "STOCKTAKE", 12, 8, "STOCKTAKE", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.quantityChange").value(4))
                .andExpect(jsonPath("$.data.currentStock").value(12));
        assertThat(currentStock(HQ, PART)).isEqualTo(12);
    }

    @Test
    @DisplayName("실사 보정 0 = 재고 소진 (예약이 없을 때). 실사 수량이 지금과 같으면 400 NO_STOCK_CHANGE")
    void stocktakeToZeroAndNoChange() throws Exception {
        insertStock(HQ, "TEST-ADJ-B", 6, 0, 0);
        given(itemClient.findBySku("TEST-ADJ-B")).willReturn(Optional.of(new ItemInfo("TEST-ADJ-B", "부품 B", "기타", true)));

        adjust(Role.HQ_MANAGER, HQ, "TEST-ADJ-B", "STOCKTAKE", 0, 6, "STOCKTAKE", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.quantityChange").value(-6))
                .andExpect(jsonPath("$.data.currentStock").value(0))
                .andExpect(jsonPath("$.data.status").value("GONE"));

        adjust(Role.HQ_MANAGER, HQ, "TEST-ADJ-B", "STOCKTAKE", 0, 0, "STOCKTAKE", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("NO_STOCK_CHANGE"));
        assertThat(movementCount("TEST-ADJ-B")).isEqualTo(1);
    }

    @Test
    @DisplayName("직접 추가: 없던 부품, 창고 조합은 현재 재고 0으로 보고 새로 만든다 (지점 창고도 가능)")
    void addNewStock() throws Exception {
        adjust(Role.ADMIN, BRANCH, PART, "INCREASE", 7, 0, "MISSING_INBOUND", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.previousStock").value(0))
                .andExpect(jsonPath("$.data.currentStock").value(7));
        assertThat(currentStock(BRANCH, PART)).isEqualTo(7);
    }

    @Test
    @DisplayName("조정 후 재고가 예약 수량 미만(음수 포함)이면 400 INVALID_ADJUSTED_STOCK, 재고와 이력은 그대로")
    void resultBelowReserved() throws Exception {
        // 현재 10, 예약 4: 감소 7 -> 3 < 4, 실사 3 -> 3 < 4, 감소 11 -> 음수
        adjust(Role.HQ_MANAGER, HQ, PART, "DECREASE", 7, 10, "DAMAGED", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTED_STOCK"));
        adjust(Role.HQ_MANAGER, HQ, PART, "STOCKTAKE", 3, 10, "STOCKTAKE", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTED_STOCK"));
        adjust(Role.HQ_MANAGER, HQ, PART, "DECREASE", 11, 10, "DAMAGED", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTED_STOCK"));
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
        assertThat(movementCount(PART)).isZero();

        adjust(Role.HQ_MANAGER, HQ, PART, "DECREASE", 6, 10, "DAMAGED", null)   // 가용 전부 -> 4 (예약과 같음)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.currentStock").value(4))
                .andExpect(jsonPath("$.data.availableStock").value(0))
                .andExpect(jsonPath("$.data.status").value("WARN"));   // 안전재고 5 미만
    }

    @Test
    @DisplayName("화면에 보였던 현재 재고와 지금 값이 다르면 409 STOCK_CHANGED (다른 사용자가 먼저 변경)")
    void stockChangedByOthers() throws Exception {
        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1, 9, "MISSING_INBOUND", null)    // 화면에는 9였는데 지금은 10
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_CHANGED"));
        adjust(Role.HQ_MANAGER, BRANCH, PART, "INCREASE", 1, 3, "MISSING_INBOUND", null) // 없는 조합은 0
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_CHANGED"));
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
        assertThat(movementCount(PART)).isZero();
    }

    @Test
    @DisplayName("같은 요청 키로 다시 보내면(버튼 두 번 클릭, 재시도) 한 번만 반영되고 처음 결과를 200으로 돌려준다")
    void sameKeyIsAppliedOnce() throws Exception {
        String first = adjustWithKey("KEY-DUP", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String adjustmentNo = JsonPath.read(first, "$.data.adjustmentNo");

        adjustWithKey("KEY-DUP", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value(adjustmentNo))   // 같은 조정 번호
                .andExpect(jsonPath("$.data.previousStock").value(10))
                .andExpect(jsonPath("$.data.quantityChange").value(2))
                .andExpect(jsonPath("$.data.currentStock").value(12));
        assertThat(currentStock(HQ, PART)).isEqualTo(12);
        assertThat(movementCount(PART)).isEqualTo(1);

        // 요청 키가 다르면 다른 조정: 현재고가 이미 12라서 409 (expectedCurrentStock 검사)
        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_CHANGED"));
    }

    @Test
    @DisplayName("리뷰 재현: 반품 +2 -> 파손 -2로 현재고가 10으로 돌아온 뒤 반품 요청을 재전송해도 다시 반영되지 않는다")
    void resendAfterStockReturnsToOriginal() throws Exception {
        adjustWithKey("KEY-RETURN", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isCreated());                                     // ① 10 -> 12
        adjustWithKey("KEY-DAMAGED", Role.HQ_MANAGER, HQ, PART, "DECREASE", 2, 12, "DAMAGED", null)
                .andExpect(status().isCreated());                                     // ② 12 -> 10
        adjustWithKey("KEY-RETURN", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isOk())                                           // ③ 재전송: 반영 안 됨
                .andExpect(jsonPath("$.data.previousStock").value(10))               // 처음 조정의 조정 전 재고
                .andExpect(jsonPath("$.data.quantityChange").value(2))               // 처음 조정의 변화량
                .andExpect(jsonPath("$.data.currentStock").value(10));               // 재고 숫자는 지금 값

        assertThat(currentStock(HQ, PART)).isEqualTo(10);
        Integer returns = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE sku = ? AND reason = 'RETURN'", Integer.class, PART);
        assertThat(returns).isEqualTo(1);
    }

    @Test
    @DisplayName("처음 조정이 성공한 뒤 부품이 비활성화되거나 Item이 장애여도 같은 요청 키의 재요청은 처음 결과를 200으로 돌려준다")
    void retryDoesNotDependOnItem() throws Exception {
        String first = adjustWithKey("KEY-ITEM", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String adjustmentNo = JsonPath.read(first, "$.data.adjustmentNo");

        // 1) 재시도 시점에 부품이 비활성화됨 -> 400이 아니라 200
        given(itemClient.findBySku(PART)).willReturn(Optional.of(new ItemInfo(PART, "조정 테스트 부품", "기타", false)));
        adjustWithKey("KEY-ITEM", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value(adjustmentNo));

        // 2) 재시도 시점에 Item 장애 -> 503이 아니라 200
        given(itemClient.findBySku(PART)).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));
        adjustWithKey("KEY-ITEM", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value(adjustmentNo));

        // 3) 같은 키, 다른 내용도 Item과 상관없이 409 (Item 장애 중)
        adjustWithKey("KEY-ITEM", Role.HQ_MANAGER, HQ, PART, "INCREASE", 3, 10, "RETURN", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ADJUSTMENT_KEY_CONFLICT"));

        // 4) 새 요청 키는 지금처럼 Item을 검증한다 (장애면 503)
        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1, 12, "RETURN", null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));

        assertThat(currentStock(HQ, PART)).isEqualTo(12);
        assertThat(movementCount(PART)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 요청 키로 다른 내용을 보내면 409 ADJUSTMENT_KEY_CONFLICT, 재고는 그대로")
    void sameKeyDifferentContent() throws Exception {
        adjustWithKey("KEY-CONFLICT", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", null)
                .andExpect(status().isCreated());

        adjustWithKey("KEY-CONFLICT", Role.HQ_MANAGER, HQ, PART, "INCREASE", 3, 10, "RETURN", null)   // 수량만 다름
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ADJUSTMENT_KEY_CONFLICT"));
        adjustWithKey("KEY-CONFLICT", Role.HQ_MANAGER, HQ, PART, "INCREASE", 2, 10, "RETURN", "메모 추가") // 메모만 다름
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ADJUSTMENT_KEY_CONFLICT"));
        assertThat(currentStock(HQ, PART)).isEqualTo(12);
        assertThat(movementCount(PART)).isEqualTo(1);
    }

    @Test
    @DisplayName("조정 후 재고가 int 최댓값(2,147,483,647)을 넘으면 400 INVALID_ADJUSTED_STOCK (500이 아니라)")
    void resultAboveIntMax() throws Exception {
        jdbcTemplate.update("UPDATE stocks SET current_stock = ? WHERE warehouse_code = ? AND sku = ?",
                Integer.MAX_VALUE - 1, HQ, PART);

        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1, Integer.MAX_VALUE - 1, "RETURN", null)   // 최댓값까지는 가능
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.currentStock").value(Integer.MAX_VALUE));

        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1, Integer.MAX_VALUE, "RETURN", null)       // 리뷰 재현
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTED_STOCK"));
        assertThat(currentStock(HQ, PART)).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    @DisplayName("ADMIN, HQ_MANAGER만 조정할 수 있다 (HQ_STAFF, 지점 사용자는 403, 토큰 없으면 401)")
    void onlyAdminAndHqManager() throws Exception {
        for (Role role : new Role[]{Role.HQ_STAFF, Role.BRANCH_MANAGER, Role.BRANCH_STAFF}) {
            String tenancy = role.name().startsWith("BRANCH") ? BRANCH : "HQ";
            mockMvc.perform(post(URL)
                            .header(HttpHeaders.AUTHORIZATION, token(role, tenancy))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(HQ, PART, "\"INCREASE\"", "1", "10", "\"OTHER\"", "\"권한 확인\"")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body(HQ, PART, "\"INCREASE\"", "1", "10", "\"OTHER\"", "\"권한 확인\"")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        assertThat(currentStock(HQ, PART)).isEqualTo(10);
    }

    @Test
    @DisplayName("Item에 없거나 비활성인 부품은 400 INVALID_ADJUSTMENT_ITEM")
    void invalidItem() throws Exception {
        adjust(Role.HQ_MANAGER, HQ, "TEST-ADJ-INACTIVE", "INCREASE", 1, 0, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_ITEM"));
        adjust(Role.HQ_MANAGER, HQ, "TEST-ADJ-UNKNOWN", "INCREASE", 1, 0, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_ITEM"));
        assertThat(movementCount("TEST-ADJ-INACTIVE") + movementCount("TEST-ADJ-UNKNOWN")).isZero();
    }

    @Test
    @DisplayName("없는 창고, 비활성 창고는 400 INVALID_ADJUSTMENT_WAREHOUSE")
    void invalidWarehouse() throws Exception {
        adjust(Role.HQ_MANAGER, "WH-NO-SUCH", PART, "INCREASE", 1, 0, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_WAREHOUSE"));
        adjust(Role.HQ_MANAGER, INACTIVE, PART, "INCREASE", 1, 0, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_WAREHOUSE"));
        assertThat(movementCount(PART)).isZero();
    }

    @Test
    @DisplayName("Item 서비스 장애면 503이고 재고는 그대로")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findBySku(PART)).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1, 10, "MISSING_INBOUND", null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
    }

    @Test
    @DisplayName("요청 값이 잘못되면 400 INVALID_INPUT_VALUE")
    void invalidInput() throws Exception {
        String inc = "\"INCREASE\"";
        String dmg = "\"DAMAGED\"";
        String[] bodies = {
                body(HQ, PART, inc, "0", "10", dmg, "null"),                         // 증가 0
                body(HQ, PART, "\"DECREASE\"", "0", "10", dmg, "null"),             // 감소 0
                body(HQ, PART, "\"STOCKTAKE\"", "-1", "10", dmg, "null"),           // 실사 음수
                body(HQ, PART, inc, "-1", "10", dmg, "null"),                        // 음수 수량
                body(HQ, PART, inc, "1.5", "10", dmg, "null"),                       // 소수
                body(HQ, PART, inc, "1000001", "10", dmg, "null"),                   // 최대 1000000 초과
                body(HQ, PART, inc, "null", "10", dmg, "null"),                      // 수량 없음
                body(HQ, PART, "\"XX\"", "1", "10", dmg, "null"),                   // 없는 유형
                body(HQ, PART, "null", "1", "10", dmg, "null"),                      // 유형 없음
                body(HQ, PART, inc, "1", "10", "null", "null"),                      // 사유 미선택
                body(HQ, PART, inc, "1", "10", "\"LOST\"", "null"),                 // 없는 사유
                body(HQ, PART, inc, "1", "10", "\"OTHER\"", "null"),                // 기타인데 메모 없음
                body(HQ, PART, inc, "1", "10", "\"OTHER\"", "\"   \""),            // 기타인데 메모 공백
                body(HQ, PART, inc, "1", "10", dmg, "\"" + "가".repeat(501) + "\""), // 메모 500자 초과
                body(HQ, PART, inc, "1", "null", dmg, "null"),                       // 화면의 현재 재고 없음
                body(HQ, PART, inc, "1", "-1", dmg, "null"),                         // 화면의 현재 재고 음수
                body(" ", PART, inc, "1", "10", dmg, "null"),                        // 창고 미선택
                body(HQ, "", inc, "1", "10", dmg, "null"),                           // 부품 미선택
                body("null", HQ, PART, inc, "1", "10", dmg, "null"),                 // 요청 키 없음
                body("\"  \"", HQ, PART, inc, "1", "10", dmg, "null"),              // 요청 키 공백
                body("\"" + "k".repeat(101) + "\"", HQ, PART, inc, "1", "10", dmg, "null"),  // 요청 키 100자 초과
        };
        for (String body : bodies) {
            mockMvc.perform(post(URL)
                            .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_MANAGER, "HQ"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
        assertThat(movementCount(PART)).isZero();
    }

    @Test
    @DisplayName("경계값: 수량 1000000, 메모 500자, 기타 + 메모는 통과")
    void boundaries() throws Exception {
        adjust(Role.HQ_MANAGER, HQ, PART, "INCREASE", 1_000_000, 10, "OTHER", "가".repeat(500))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.currentStock").value(1_000_010));
    }

    @Test
    @DisplayName("조정 이력은 이동 이력(M1)에서 조정 번호로 찾을 수 있고 사유, 메모가 함께 나온다")
    void adjustmentShownInMovements() throws Exception {
        String response = adjust(Role.HQ_MANAGER, HQ, PART, "STOCKTAKE", 8, 10, "STOCKTAKE", "정기 실사")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String adjustmentNo = JsonPath.read(response, "$.data.adjustmentNo");

        mockMvc.perform(get("/api/inventory/movements")
                        .param("referenceNo", adjustmentNo)
                        .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].movementType").value("ADJUST"))
                .andExpect(jsonPath("$.data.content[0].quantityChange").value(-2))
                .andExpect(jsonPath("$.data.content[0].reason").value("STOCKTAKE"))
                .andExpect(jsonPath("$.data.content[0].memo").value("정기 실사"));
    }

    // ===== 도우미 =====

    // 요청마다 새 요청 키 (서로 다른 조정)
    @Test
    @DisplayName("품번 끝 공백만 다른 두 행이 있으면 요청한 품번과 정확히 같은 행만 조정한다 (S4 리뷰와 같은 문제)")
    void exactSkuMatch() throws Exception {
        String spaced = PART + " ";   // 입고는 끝 공백까지 그대로 저장한다
        insertStock(HQ, spaced, 7, 0, 0);
        given(itemClient.findBySku(spaced)).willReturn(Optional.of(new ItemInfo(spaced, "공백 품번", "기타", true)));

        adjust(Role.HQ_MANAGER, HQ, spaced, "INCREASE", 3, 7, "MISSING_INBOUND", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sku").value(spaced))
                .andExpect(jsonPath("$.data.previousStock").value(7))
                .andExpect(jsonPath("$.data.currentStock").value(10));
        assertThat(currentStock(HQ, spaced)).isEqualTo(10);
        assertThat(currentStock(HQ, PART)).isEqualTo(10);   // 공백 없는 행은 그대로 (setUp 값)
        Integer movementSkus = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE warehouse_code = ? AND sku = ?", Integer.class, HQ, PART);
        assertThat(movementSkus).isZero();                  // 공백 없는 품번으로 이력이 남지 않는다
    }

    @Test
    @DisplayName("창고 코드 끝 공백만 다른 두 창고가 있으면 요청한 창고와 정확히 같은 행만 조정한다")
    void exactWarehouseCodeMatch() throws Exception {
        String spacedHq = HQ + " ";   // 창고 등록도 끝 공백까지 그대로 저장한다
        warehouseRepository.saveAndFlush(Warehouse.create(spacedHq, "공백 창고", WarehouseType.HQ, "서울", null));
        insertStock(spacedHq, PART, 3, 0, 0);

        adjust(Role.HQ_MANAGER, spacedHq, PART, "INCREASE", 2, 3, "MISSING_INBOUND", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.warehouseCode").value(spacedHq))
                .andExpect(jsonPath("$.data.currentStock").value(5));
        assertThat(currentStock(spacedHq, PART)).isEqualTo(5);
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
    }

    @Test
    @DisplayName("창고 코드, 품번의 공백을 지워 주지 않는다: 앞뒤 공백을 붙이면 다른 값으로 보고 기존 행은 그대로")
    void doesNotStripCodes() throws Exception {
        // 그런 창고가 없음 -> 조정 창고 오류 400
        adjust(Role.HQ_MANAGER, " " + HQ, PART, "INCREASE", 1, 10, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_WAREHOUSE"));
        // Item에 없는 품번(" TEST-ADJ-A") -> 조정 부품 오류 400 (지우고 찾으면 TEST-ADJ-A가 조정됐다)
        adjust(Role.HQ_MANAGER, HQ, " " + PART, "INCREASE", 1, 10, "MISSING_INBOUND", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_ADJUSTMENT_ITEM"));
        assertThat(currentStock(HQ, PART)).isEqualTo(10);
    }

    private ResultActions adjust(Role role, String warehouseCode, String sku, String type, int quantity,
                                 int expectedCurrentStock, String reason, String memo) throws Exception {
        return adjustWithKey(UUID.randomUUID().toString(), role, warehouseCode, sku, type, quantity,
                expectedCurrentStock, reason, memo);
    }

    // 요청 키를 정해서 보낸다 (재시도 확인용)
    private ResultActions adjustWithKey(String idempotencyKey, Role role, String warehouseCode, String sku, String type,
                                        int quantity, int expectedCurrentStock, String reason, String memo)
            throws Exception {
        return mockMvc.perform(post(URL)
                .header(HttpHeaders.AUTHORIZATION, token(role, "HQ"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("\"" + idempotencyKey + "\"", warehouseCode, sku, "\"" + type + "\"",
                        String.valueOf(quantity), String.valueOf(expectedCurrentStock), "\"" + reason + "\"",
                        memo == null ? "null" : "\"" + memo + "\"")));
    }

    // 창고, 부품 외의 값은 JSON 값 그대로 넣는다 (1.5, null, 없는 enum 같은 잘못된 값을 보내기 위해). 요청 키는 새로 만든다
    private static String body(String warehouseCode, String sku, String type, String quantity,
                               String expectedCurrentStock, String reason, String memo) {
        return body("\"" + UUID.randomUUID() + "\"", warehouseCode, sku, type, quantity, expectedCurrentStock, reason, memo);
    }

    private static String body(String idempotencyKey, String warehouseCode, String sku, String type, String quantity,
                               String expectedCurrentStock, String reason, String memo) {
        return """
                {"idempotencyKey": %s, "warehouseCode": "%s", "sku": "%s", "type": %s, "quantity": %s,
                 "expectedCurrentStock": %s, "reason": %s, "memo": %s}
                """.formatted(idempotencyKey, warehouseCode, sku, type, quantity, expectedCurrentStock, reason, memo);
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

    // SQL로 확인하기 전에 flush: 재고 변경은 변경 감지라서 커밋(또는 flush) 때 UPDATE된다.
    // 테스트는 롤백되므로 커밋이 없다 -> 직접 flush해야 DB에서 바뀐 값이 보인다.
    private int currentStock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, warehouseCode, sku);
    }

    private int movementCount(String sku) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM stock_movements WHERE sku = ?", Integer.class, sku);
    }
}
