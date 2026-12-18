package erp.inventory.stock.presentation.internal;

import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


/*
 * 즉시 출고 API(I2)를 HTTP 요청/응답 수준에서 검증한다.
 * 시드 데이터에 흔들리지 않도록 테스트 전용 본사 창고(WH-HQ-905)와 재고를 만들어 쓴다.
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
public class OutboundControllerTest {

    private static final String URL = "/internal/inventory/outbounds";
    private static final String WH = "WH-HQ-905";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private WarehouseRepository warehouseRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        // saveAndFlush: 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영
        warehouseRepository.saveAndFlush(Warehouse.create(WH, "출고 테스트 본사", WarehouseType.HQ, "서울", null));
        insertStock("PART-A", 10, 0);  // 가용 10
        insertStock("PART-B", 10, 8);  // 가용 2 (8개는 다른 주문이 예약)
    }

    @Test
    @DisplayName("출고하면 201과 함께 현재고가 줄고, 이력은 음수, 응답 수량은 양수로 기록된다")
    void ship() throws Exception {
        ship("""
                {"referenceNo": "SO-TEST-001", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001", "performedByName": "김출고",
                 "items": [{"sku": "PART-B", "quantity": 2}, {"sku": "PART-A", "quantity": 4}]}
                """)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.referenceNo").value("SO-TEST-001"))
                .andExpect(jsonPath("$.data.items[0].sku").value("PART-A"))  // 응답은 sku 순
                .andExpect(jsonPath("$.data.items[0].quantity").value(4))   // 출고 수량은 양수
                .andExpect(jsonPath("$.data.items[1].sku").value("PART-B"))
                .andExpect(jsonPath("$.data.items[1].quantity").value(2));

        assertThat(currentStock("PART-A")).isEqualTo(6);
        assertThat(currentStock("PART-B")).isEqualTo(8);   // 가용 2를 모두 출고 -> 예약분 8만 남음
        assertThat(quantityChangeSum("SO-TEST-001")).isEqualTo(-6);  // 이력은 음수로 기록
        assertThat(performedByNames("SO-TEST-001")).containsExactly("김출고", "김출고");
    }

    @Test
    @DisplayName("담당자 이름은 선택이다: 없거나 공백이면 이름 없이(null) 출고된다")
    void shipWithoutPerformedByName() throws Exception {
        ship(body("SO-TEST-NAME-1", WH, "PART-A", 1)).andExpect(status().isCreated());
        ship("""
                {"referenceNo": "SO-TEST-NAME-2", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001", "performedByName": "  ",
                 "items": [{"sku": "PART-A", "quantity": 1}]}
                """)
                .andExpect(status().isCreated());

        assertThat(performedByNames("SO-TEST-NAME-1")).containsExactly((String) null);
        assertThat(performedByNames("SO-TEST-NAME-2")).containsExactly((String) null);
    }

    @Test
    @DisplayName("같은 referenceNo로 다시 요청하면 재고는 그대로이고 200과 함께 처음 결과를 돌려준다")
    void shipAgainWithSameReferenceNo() throws Exception {
        ship(body("SO-TEST-002", WH, "PART-A", 3)).andExpect(status().isCreated());

        ship(body("SO-TEST-002", WH, "PART-A", 3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].quantity").value(3));

        assertThat(currentStock("PART-A")).isEqualTo(7);  // 한 번만 출고
    }

    @Test
    @DisplayName("같은 referenceNo로 다른 내용을 요청하면 409 REFERENCE_NO_CONFLICT이고 재고는 그대로다")
    void shipAgainWithDifferentContent() throws Exception {
        ship(body("SO-TEST-007", WH, "PART-A", 3)).andExpect(status().isCreated());

        String[] differentBodies = {
                body("SO-TEST-007", WH, "PART-A", 9),           // 수량이 다름
                body("SO-TEST-007", WH, "PART-B", 3),           // 부품이 다름
                body("SO-TEST-007", "WH-HQ-001", "PART-A", 3),  // 창고가 다름
                """
                {"referenceNo": "SO-TEST-007", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 3}, {"sku": "PART-B", "quantity": 1}]}
                """                                              // 부품이 추가됨
        };
        for (String differentBody : differentBodies) {
            ship(differentBody)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));
        }

        assertThat(currentStock("PART-A")).isEqualTo(7);   // 처음 3개만 출고
        assertThat(currentStock("PART-B")).isEqualTo(10);
    }

    @Test
    @DisplayName("가용 재고보다 많이 출고하면 409 INSUFFICIENT_STOCK이고, 다른 부품도 출고되지 않는다")
    void insufficientStock() throws Exception {
        // PART-A는 충분하지만 PART-B는 가용 2 < 3 -> 요청 전체 실패
        ship("""
                {"referenceNo": "SO-TEST-003", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 1}, {"sku": "PART-B", "quantity": 3}]}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));

        assertThat(currentStock("PART-A")).isEqualTo(10);  // 전부 또는 전무
        assertThat(currentStock("PART-B")).isEqualTo(10);
    }

    @Test
    @DisplayName("재고 행이 없는 부품을 출고하면 409 INSUFFICIENT_STOCK")
    void shipUnknownSku() throws Exception {
        ship(body("SO-TEST-004", WH, "PART-NONE", 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_STOCK"));
    }

    @Test
    @DisplayName("요청 값이 잘못되면 400 INVALID_INPUT_VALUE")
    void invalidInput() throws Exception {
        String[] invalidBodies = {
                // items 비어 있음
                """
                {"referenceNo": "SO-TEST-005", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001", "items": []}
                """,
                // 수량 0
                body("SO-TEST-005", WH, "PART-A", 0),
                // 같은 sku 중복
                """
                {"referenceNo": "SO-TEST-005", "warehouseCode": "WH-HQ-905", "performedBy": "HQ001",
                 "items": [{"sku": "PART-A", "quantity": 1}, {"sku": "PART-A", "quantity": 2}]}
                """
        };
        for (String invalidBody : invalidBodies) {
            ship(invalidBody)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        assertThat(currentStock("PART-A")).isEqualTo(10);
    }

    @Test
    @DisplayName("출고 창고가 없는 창고, 지점 창고, 비활성 본사 창고면 400 INVALID_OUTBOUND_WAREHOUSE")
    void invalidOutboundWarehouse() throws Exception {
        Warehouse inactiveHq = Warehouse.create("WH-HQ-906", "비활성 본사", WarehouseType.HQ, "서울", null);
        inactiveHq.deactivate();
        warehouseRepository.save(inactiveHq);

        // 요청마다 다른 번호: 테스트 트랜잭션 하나를 같이 쓰므로 같은 번호면 두 번째부터 "이미 처리됨"이 된다
        String[] warehouseCodes = {"WH-XX-999", "WH-BR-001", "WH-HQ-906"};
        for (int i = 0; i < warehouseCodes.length; i++) {
            ship(body("SO-TEST-006-" + i, warehouseCodes[i], "PART-A", 1))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_OUTBOUND_WAREHOUSE"));
        }
    }


    // ===== 도우미 =====

    private ResultActions ship(String body) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // 부품 하나짜리 요청 본문
    private String body(String referenceNo, String warehouseCode, String sku, int quantity) {
        return """
                {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001",
                 "items": [{"sku": "%s", "quantity": %d}]}
                """.formatted(referenceNo, warehouseCode, sku, quantity);
    }

    // 테스트 재고 생성 (안전재고는 이 테스트와 무관하므로 0)
    private void insertStock(String sku, int current, int reserved) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, ?, ?, 0)
                """, sku, WH, current, reserved);
    }

    // flush: 변경 감지로 미뤄진 UPDATE를 DB에 먼저 보낸 뒤 SQL로 확인 (InboundControllerTest와 같은 이유)
    private int currentStock(String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?", Integer.class, WH, sku);
    }

    private int quantityChangeSum(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT sum(quantity_change) FROM stock_movements WHERE reference_no = ? AND movement_type = 'OUTBOUND'",
                Integer.class, referenceNo);
    }

    // 이 번호로 남은 이력들의 담당자 이름 (sku 순)
    private List<String> performedByNames(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForList(
                "SELECT performed_by_name FROM stock_movements WHERE reference_no = ? ORDER BY sku",
                String.class, referenceNo);
    }
}
