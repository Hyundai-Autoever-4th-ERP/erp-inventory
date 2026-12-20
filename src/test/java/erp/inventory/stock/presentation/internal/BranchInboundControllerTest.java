package erp.inventory.stock.presentation.internal;

import com.jayway.jsonpath.JsonPath;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 지점 입고 반영 API(I6) 테스트.
 *
 * 테스트 전용 창고
 *   WH-HQ-910 (본사, 출고 창고)  <- WH-BR-910 (활성 지점), WH-BR-913 (활성 지점), WH-BR-912 (비활성 지점)
 *   WH-HQ-911 (다른 본사)       <- WH-BR-911 (다른 본사에서 공급받는 지점)
 * 출고는 실제 API(I2, I3 -> I4)로 만든 뒤 지점 입고를 요청한다.
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
class BranchInboundControllerTest {

    private static final String HQ = "WH-HQ-910";
    private static final String BRANCH = "WH-BR-910";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        warehouseRepository.save(Warehouse.create(HQ, "지점입고 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create("WH-HQ-911", "지점입고 테스트 다른 본사", WarehouseType.HQ, "부산", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "지점입고 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.save(Warehouse.create("WH-BR-911", "다른 본사의 지점", WarehouseType.BRANCH, "부산", "WH-HQ-911"));
        warehouseRepository.save(Warehouse.create("WH-BR-913", "같은 본사의 다른 지점", WarehouseType.BRANCH, "서울", HQ));
        Warehouse inactiveBranch = Warehouse.create("WH-BR-912", "비활성 지점", WarehouseType.BRANCH, "서울", HQ);
        inactiveBranch.deactivate();
        warehouseRepository.save(inactiveBranch);
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        // 출고할 본사 재고
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES ('TEST-PART-A', ?, 100, 0, 0), ('TEST-PART-B', ?, 100, 0, 0)
                """, HQ, HQ);
    }

    @Test
    @DisplayName("출고된 물품을 일부만 받으면 201과 함께 지점 현재고가 실수령량만큼 늘고, 응답에 출고 수량과 실수령량이 함께 나온다")
    void receivePartially() throws Exception {
        ship("SO-I6-001", 10, 5);

        receive("SO-I6-001", BRANCH, items(8, 5))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.referenceNo").value("SO-I6-001"))
                .andExpect(jsonPath("$.data.warehouseCode").value(BRANCH))
                .andExpect(jsonPath("$.data.items[0].sku").value("TEST-PART-A"))
                .andExpect(jsonPath("$.data.items[0].shippedQuantity").value(10))
                .andExpect(jsonPath("$.data.items[0].receivedQuantity").value(8))
                .andExpect(jsonPath("$.data.items[1].sku").value("TEST-PART-B"))
                .andExpect(jsonPath("$.data.items[1].receivedQuantity").value(5));

        assertThat(currentStock(BRANCH, "TEST-PART-A")).isEqualTo(8);   // 처음 받는 부품 -> 지점 재고 행 생성
        assertThat(currentStock(BRANCH, "TEST-PART-B")).isEqualTo(5);
        assertThat(currentStock(HQ, "TEST-PART-A")).isEqualTo(90);      // 본사는 출고(I2) 때 이미 -10, 지점 입고로는 안 바뀜
        assertThat(inboundMovementCount("SO-I6-001")).isEqualTo(2);
        assertThat(jdbcTemplate.queryForList(
                "SELECT performed_by_name FROM stock_movements WHERE reference_no = ? AND movement_type = 'INBOUND'",
                String.class, "SO-I6-001")).containsOnly("이지점");
    }

    @Test
    @DisplayName("같은 번호로 다시 요청하면 같은 내용은 200(재고 그대로), 다른 내용은 409 REFERENCE_NO_CONFLICT")
    void receiveAgain() throws Exception {
        ship("SO-I6-002", 10, 0);

        receive("SO-I6-002", BRANCH, items(8, null)).andExpect(status().isCreated());

        receive("SO-I6-002", BRANCH, items(8, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].shippedQuantity").value(10))
                .andExpect(jsonPath("$.data.items[0].receivedQuantity").value(8));

        receive("SO-I6-002", BRANCH, items(7, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));

        assertThat(currentStock(BRANCH, "TEST-PART-A")).isEqualTo(8);   // 한 번만 반영
        assertThat(inboundMovementCount("SO-I6-002")).isEqualTo(1);
    }

    @Test
    @DisplayName("0개 받은 부품은 응답에 0으로 나오고, 지점 재고와 이력은 생기지 않는다")
    void receiveZeroQuantity() throws Exception {
        ship("SO-I6-003", 3, 2);

        receive("SO-I6-003", BRANCH, items(0, 2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.items[0].shippedQuantity").value(3))
                .andExpect(jsonPath("$.data.items[0].receivedQuantity").value(0))
                .andExpect(jsonPath("$.data.items[1].receivedQuantity").value(2));

        assertThat(stockRowCount(BRANCH, "TEST-PART-A")).isZero();
        assertThat(currentStock(BRANCH, "TEST-PART-B")).isEqualTo(2);
        assertThat(inboundMovementCount("SO-I6-003")).isEqualTo(1);
    }

    @Test
    @DisplayName("예약 확정(I4)으로 출고된 물품도 지점 입고할 수 있다")
    void receiveAfterReservationConfirm() throws Exception {
        String reserved = mockMvc.perform(post("/internal/inventory/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"referenceNo": "SO-I6-004", "warehouseCode": "%s", "performedBy": "HQ001",
                                 "items": [{"sku": "TEST-PART-A", "quantity": 4}]}
                                """.formatted(HQ)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long reservationId = ((Number) JsonPath.read(reserved, "$.data.reservationId")).longValue();

        mockMvc.perform(post("/internal/inventory/reservations/" + reservationId + "/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"performedBy\": \"HQ001\"}"))
                .andExpect(status().isOk());

        receive("SO-I6-004", BRANCH, items(4, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.items[0].shippedQuantity").value(4));

        receive("SO-I6-004", BRANCH, items(4, null)).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForList("""
                SELECT quantity_change FROM stock_movements
                WHERE reference_no = 'SO-I6-004' ORDER BY id
                """, Integer.class)).containsExactly(-4, 4);
        assertThat(currentStock(HQ, "TEST-PART-A")).isEqualTo(96);
        assertThat(currentStock(BRANCH, "TEST-PART-A")).isEqualTo(4);
    }

    @Test
    @DisplayName("출고되지 않은 번호면 404 OUTBOUND_NOT_FOUND (예약만 하고 출고 전인 경우 포함)")
    void outboundNotFound() throws Exception {
        receive("SO-I6-005", BRANCH, items(1, null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("OUTBOUND_NOT_FOUND"));

        // 예약(I3)만 하고 확정(I4) 전 -> 아직 본사에서 나가지 않았으므로 받을 수 없다
        mockMvc.perform(post("/internal/inventory/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"referenceNo": "SO-I6-006", "warehouseCode": "%s", "performedBy": "HQ001",
                                 "items": [{"sku": "TEST-PART-A", "quantity": 1}]}
                                """.formatted(HQ)))
                .andExpect(status().isCreated());

        receive("SO-I6-006", BRANCH, items(1, null))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("OUTBOUND_NOT_FOUND"));
    }

    @Test
    @DisplayName("받는 창고가 없는 창고, 본사 창고, 비활성 지점, 다른 본사의 지점이면 400 INVALID_RECEIVING_WAREHOUSE")
    void invalidReceivingWarehouse() throws Exception {
        // 요청마다 다른 번호를 쓴다: 이 테스트는 요청들이 테스트 트랜잭션 하나를 같이 쓰므로,
        // 실패한 요청의 번호 선점이 테스트가 끝날 때까지 롤백되지 않는다. (실제로는 요청마다 롤백)
        String[] warehouseCodes = {"WH-XX-999", HQ, "WH-BR-912", "WH-BR-911"};
        for (int i = 0; i < warehouseCodes.length; i++) {
            String referenceNo = "SO-I6-007-" + i;
            ship(referenceNo, 1, 0);

            receive(referenceNo, warehouseCodes[i], items(1, null))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_RECEIVING_WAREHOUSE"));
            assertThat(inboundMovementCount(referenceNo)).isZero();
        }
    }

    @Test
    @DisplayName("품목이 출고와 다르거나(빠짐, 추가) 실수령량이 출고 수량보다 많으면 400 INVALID_RECEIVED_ITEMS")
    void invalidReceivedItems() throws Exception {
        String[] itemsList = {
                items(2, null),                                                  // B가 빠짐
                """
                [{"sku": "TEST-PART-A", "receivedQuantity": 2}, {"sku": "TEST-PART-B", "receivedQuantity": 2},
                 {"sku": "TEST-PART-C", "receivedQuantity": 1}]""",              // 출고되지 않은 C
                items(3, 2)                                                      // A: 출고 2개인데 3개 수령
        };
        for (int i = 0; i < itemsList.length; i++) {
            String referenceNo = "SO-I6-008-" + i;
            ship(referenceNo, 2, 2);

            receive(referenceNo, BRANCH, itemsList[i])
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_RECEIVED_ITEMS"));
            assertThat(inboundMovementCount(referenceNo)).isZero();
        }
    }

    @Test
    @DisplayName("요청 값이 잘못되면 400 INVALID_INPUT_VALUE (음수, 수량 누락, 빈 창고, 빈 목록, 같은 sku 중복)")
    void invalidInput() throws Exception {
        ship("SO-I6-009", 2, 2);

        String[] bodies = {
                body(BRANCH, items(-1, 2)),
                body(BRANCH, "[{\"sku\": \"TEST-PART-A\"}]"),
                body(" ", items(2, 2)),
                body(BRANCH, "[]"),
                body(BRANCH, """
                        [{"sku": "TEST-PART-A", "receivedQuantity": 1}, {"sku": "TEST-PART-A", "receivedQuantity": 1}]""")
        };
        for (String body : bodies) {
            mockMvc.perform(post(receiveUrl("SO-I6-009")).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        assertThat(inboundMovementCount("SO-I6-009")).isZero();
    }

    @Test
    @DisplayName("소수 수량(-0.5, 1.9, 2.0)은 정수로 바꾸지 않고 400으로 거절하며, 입고 번호도 남지 않아 같은 번호로 정수 수량을 보내면 201")
    void decimalQuantityRejected() throws Exception {
        ship("SO-I6-012", 2, 0);

        for (String decimal : new String[]{"-0.5", "1.9", "2.0"}) {
            receive("SO-I6-012", BRANCH, "[{\"sku\": \"TEST-PART-A\", \"receivedQuantity\": %s}]".formatted(decimal))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
        // JSON을 읽는 단계에서 거절되어 서비스까지 가지 않는다 -> 입고 번호 선점(inbound_receipts)도, 이력도 없다
        assertThat(receiptCount("SO-I6-012")).isZero();
        assertThat(inboundMovementCount("SO-I6-012")).isZero();

        // 같은 번호로 정수 수량을 보내면 처음 입고로 처리된다
        receive("SO-I6-012", BRANCH, items(2, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.items[0].receivedQuantity").value(2));
        assertThat(currentStock(BRANCH, "TEST-PART-A")).isEqualTo(2);
    }

    @Test
    @DisplayName("모든 품목을 0개 받은 번호로 다시 요청하면 같은 지점은 200, 다른 지점은 409 (입고 이력이 없어도 받은 창고로 비교)")
    void receiveAllZeroAgain() throws Exception {
        ship("SO-I6-010", 2, 0);

        receive("SO-I6-010", BRANCH, items(0, null)).andExpect(status().isCreated());
        assertThat(inboundMovementCount("SO-I6-010")).isZero();  // 0개 수령 -> 입고 이력 없음

        receive("SO-I6-010", BRANCH, items(0, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCode").value(BRANCH))
                .andExpect(jsonPath("$.data.items[0].receivedQuantity").value(0));

        // WH-BR-913은 같은 본사에서 공급받는 활성 지점이라 처음 요청이었다면 받을 수 있다. 하지만 처음 받은 지점과 다르다
        receive("SO-I6-010", "WH-BR-913", items(0, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));
    }

    @Test
    @DisplayName("0개로 받은 품목을 재요청에서 빠뜨리면 400 INVALID_RECEIVED_ITEMS (0개로 명시한 것과 누락은 다르다)")
    void receiveAgainWithoutZeroItem() throws Exception {
        ship("SO-I6-011", 1, 1);

        receive("SO-I6-011", BRANCH, items(1, 0)).andExpect(status().isCreated());

        // B 누락: 재요청도 품목이 출고와 같아야 한다
        receive("SO-I6-011", BRANCH, items(1, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_RECEIVED_ITEMS"));

        // B를 0개로 명시하면 처음과 같은 요청 -> 200
        receive("SO-I6-011", BRANCH, items(1, 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[1].receivedQuantity").value(0));

        // B를 1개로 바꾸면 처음과 다른 요청 -> 409
        receive("SO-I6-011", BRANCH, items(1, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REFERENCE_NO_CONFLICT"));

        assertThat(currentStock(BRANCH, "TEST-PART-A")).isEqualTo(1);   // 한 번만 반영
        assertThat(stockRowCount(BRANCH, "TEST-PART-B")).isZero();
    }


    // ===== 도우미 =====

    // 즉시 출고(I2)로 본사에서 내보낸다. 수량 0인 부품은 출고 목록에서 뺀다.
    private void ship(String referenceNo, int quantityA, int quantityB) throws Exception {
        String items = quantityB == 0
                ? "[{\"sku\": \"TEST-PART-A\", \"quantity\": %d}]".formatted(quantityA)
                : "[{\"sku\": \"TEST-PART-A\", \"quantity\": %d}, {\"sku\": \"TEST-PART-B\", \"quantity\": %d}]"
                .formatted(quantityA, quantityB);
        mockMvc.perform(post("/internal/inventory/outbounds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"referenceNo": "%s", "warehouseCode": "%s", "performedBy": "HQ001", "items": %s}
                                """.formatted(referenceNo, HQ, items)))
                .andExpect(status().isCreated());
    }

    private ResultActions receive(String referenceNo, String warehouseCode, String items) throws Exception {
        return mockMvc.perform(post(receiveUrl(referenceNo))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(warehouseCode, items)));
    }

    private static String receiveUrl(String referenceNo) {
        return "/internal/inventory/outbounds/" + referenceNo + "/receive";
    }

    private static String body(String warehouseCode, String items) {
        return """
                {"receivingWarehouseCode": "%s", "performedBy": "BR001", "performedByName": "이지점", "items": %s}
                """.formatted(warehouseCode, items);
    }

    // 수령 목록 (B가 null이면 A만)
    private static String items(int receivedA, Integer receivedB) {
        if (receivedB == null) {
            return "[{\"sku\": \"TEST-PART-A\", \"receivedQuantity\": %d}]".formatted(receivedA);
        }
        return "[{\"sku\": \"TEST-PART-A\", \"receivedQuantity\": %d}, {\"sku\": \"TEST-PART-B\", \"receivedQuantity\": %d}]"
                .formatted(receivedA, receivedB);
    }

    // 변경 감지로 미뤄진 UPDATE를 flush()로 먼저 DB에 보낸 뒤 SQL로 확인한다 (I1 테스트와 같은 이유)
    private int currentStock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT current_stock FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouseCode, sku);
    }

    private int stockRowCount(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stocks WHERE warehouse_code = ? AND sku = ?",
                Integer.class, warehouseCode, sku);
    }

    private int receiptCount(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM inbound_receipts WHERE reference_no = ?", Integer.class, referenceNo);
    }

    private int inboundMovementCount(String referenceNo) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_movements WHERE reference_no = ? AND movement_type = 'INBOUND'",
                Integer.class, referenceNo);
    }
}