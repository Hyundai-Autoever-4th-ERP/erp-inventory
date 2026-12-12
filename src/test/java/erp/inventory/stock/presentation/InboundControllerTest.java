package erp.inventory.stock.presentation;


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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 입고 반영 API(I1)를 HTTP 요청/응답 수준에서 검증한다.
 * @Transactional: 테스트가 끝나면 롤백 -> 입고 결과가 DB에 남지 않는다.
 */
@SpringBootTest
@Transactional
class InboundControllerTest {

    private static final String URL = "/internal/inventory/inbounds";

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
    }

    @Test
    @DisplayName("입고하면 201과 함께 현재고가 늘고, 처음 들어오는 부품은 재고 행이 새로 생긴다")
    void receive() throws Exception {
        // 실행마다 고유한 SKU -> 로컬 DB에 남은 데이터와 겹치지 않는다 ("NEW-"로 시작해 OIL-보다 앞에 정렬)
        String newSku = "NEW-PART-" + UUID.randomUUID();
        int before = currentStock("WH-HQ-001", "OIL-FLT-001");

        receive("""
                {"referenceNo": "GR-TEST-001", "warehouseCode": "WH-HQ-001", "performedBy": "HQ001",
                 "items": [{"sku": "OIL-FLT-001", "quantity": 5}, {"sku": "%s", "quantity": 3}]}
                """.formatted(newSku))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.referenceNo").value("GR-TEST-001"))
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.items[0].sku").value(newSku))  // 응답은 sku 순
                .andExpect(jsonPath("$.data.items[0].quantity").value(3))
                .andExpect(jsonPath("$.data.items[1].sku").value("OIL-FLT-001"));

        assertThat(currentStock("WH-HQ-001", "OIL-FLT-001")).isEqualTo(before + 5);
        assertThat(currentStock("WH-HQ-001", newSku)).isEqualTo(3);
        assertThat(inboundMovementCount("GR-TEST-001")).isEqualTo(2);
    }

    @Test
    @DisplayName("같은 referenceNo로 다시 요청하면 재고는 그대로이고 200과 함께 처음 결과를 돌려준다")
    void receiveAgainWithSameReferenceNo() throws Exception {
        int before = currentStock("WH-HQ-001", "OIL-FLT-001");

        receive(body("GR-TEST-002", "WH-HQ-001", "OIL-FLT-001", 5))
                .andExpect(status().isCreated());

        // 수량을 바꿔서 다시 보내도 처음 반영된 결과(5)가 돌아온다
        receive(body("GR-TEST-002", "WH-HQ-001", "OIL-FLT-001", 5))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].quantity").value(5));

        assertThat(currentStock("WH-HQ-001", "OIL-FLT-001")).isEqualTo(before + 5);  // 한 번만 반영
        assertThat(inboundMovementCount("GR-TEST-002")).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 referenceNo로 다른 내용을 요청하면 409 REFERENCE_NO_CONFLICT이고 재고는 그대로다")
    void receiveAgainWithDifferentContent() throws Exception {
        int before = currentStock("WH-HQ-001", "OIL-FLT-001");

        receive(body("GR-TEST-005", "WH-HQ-001", "OIL-FLT-001", 5))
                .andExpect(status().isCreated());

        String[] differentBodies = {
                body("GR-TEST-005", "WH-HQ-001", "OIL-FLT-001", 99),  // 수량이 다름
                body("GR-TEST-005", "WH-HQ-001", "NEW-PART-X", 5),    // 부품이 다름
                body("GR-TEST-005", "WH-HQ-002", "OIL-FLT-001", 5),   // 창고가 다름
                """
                {"referenceNo": "GR-TEST-005", "warehouseCode": "WH-HQ-001", "performedBy": "HQ001",
                 "items": [{"sku": "OIL-FLT-001", "quantity": 5}, {"sku": "NEW-PART-X", "quantity": 1}]}
                """                                                    // 부품이 추가됨
        };
        for (String differentBody : differentBodies) {
            receive(differentBody)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));
        }

        assertThat(currentStock("WH-HQ-001", "OIL-FLT-001")).isEqualTo(before + 5);  // 처음 5개만 반영
        assertThat(inboundMovementCount("GR-TEST-005")).isEqualTo(1);
    }


    @Test
    @DisplayName("요청 값이 잘못되면 400 INVALID_INPUT_VALUE")
    void invalidInput() throws Exception {
        String[] invalidBodies = {
                // items 비어 있음
                """
                {"referenceNo": "GR-TEST-003", "warehouseCode": "WH-HQ-001", "performedBy": "HQ001", "items": []}
                """,
                // items 원소가 null
                """
                {"referenceNo": "GR-TEST-003", "warehouseCode": "WH-HQ-001", "performedBy": "HQ001", "items": [null]}
                """,
                // referenceNo 공백
                body(" ", "WH-HQ-001", "OIL-FLT-001", 1),
                // sku 공백
                body("GR-TEST-003", "WH-HQ-001", " ", 1),
                // 수량 0
                body("GR-TEST-003", "WH-HQ-001", "OIL-FLT-001", 0),
                // 같은 sku 중복
                """
                {"referenceNo": "GR-TEST-003", "warehouseCode": "WH-HQ-001", "performedBy": "HQ001",
                 "items": [{"sku": "OIL-FLT-001", "quantity": 1}, {"sku": "OIL-FLT-001", "quantity": 2}]}
                """
        };
        for (String invalidBody : invalidBodies) {
            receive(invalidBody)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        assertThat(inboundMovementCount("GR-TEST-003")).isZero();  // 아무것도 반영되지 않음
    }

    @Test
    @DisplayName("입고 창고가 없는 창고, 지점 창고, 비활성 본사 창고면 400 INVALID_INBOUND_WAREHOUSE")
    void invalidInboundWarehouse() throws Exception {
        Warehouse inactiveHq = Warehouse.create("WH-HQ-903", "비활성 본사", WarehouseType.HQ, "서울", null);
        inactiveHq.deactivate();
        warehouseRepository.save(inactiveHq);

        // 요청마다 다른 입고 번호를 쓴다.
        // 실제로는 요청마다 트랜잭션이 따로라 400이면 입고 번호 선점도 롤백되지만,
        // 이 테스트는 세 요청이 테스트 트랜잭션 하나를 같이 쓰므로 같은 번호면 두 번째부터 "이미 처리됨"이 된다.
        String[] warehouseCodes = {"WH-XX-999", "WH-BR-001", "WH-HQ-903"};
        for (int i = 0; i < warehouseCodes.length; i++) {
            receive(body("GR-TEST-004-" + i, warehouseCodes[i], "OIL-FLT-001", 1))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INBOUND_WAREHOUSE"));
            assertThat(inboundMovementCount("GR-TEST-004-" + i)).isZero();
        }
    }


    // ===== 도우미 =====

    private ResultActions receive(String body) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // 부품 하나짜리 요청 본문
    private String body(String referenceNo, String warehouseCode, String sku, int quantity) {
        return """
                {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001",
                 "items": [{"sku": "%s", "quantity": %d}]}
                """.formatted(referenceNo, warehouseCode, sku, quantity);
    }

    // DB의 현재고 조회.
    // 재고 증가는 변경 감지로 "커밋 직전"에 UPDATE되는데, 이 테스트는 커밋하지 않고 롤백한다.
    // 그래서 flush()로 지금까지의 변경을 DB에 먼저 보낸 뒤 SQL로 확인한다.
    private int currentStock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouseCode, sku);
    }

    private int inboundMovementCount(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ? AND movement_type = 'INBOUND'",
                Integer.class, referenceNo);
    }
}
