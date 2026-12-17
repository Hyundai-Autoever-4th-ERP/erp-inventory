package erp.inventory.stock.presentation;

import erp.inventory.client.item.ItemClient;
import erp.inventory.client.item.ItemInfo;
import erp.inventory.global.auth.Role;
import erp.inventory.global.exception.BusinessException;
import erp.inventory.global.exception.ErrorCode;
import erp.inventory.global.time.TimeZones;
import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import erp.inventory.warehouse.domain.WarehouseType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * 재고 이동 이력 API(M1) 테스트.
 *
 * 테스트 전용 창고(WH-HQ-905, WH-BR-905)에 이력을 SQL로 직접 넣는다. 기록 시각을 정해서 넣어야
 * 기간, 정렬, 한국 날짜 경계를 검증할 수 있기 때문이다.
 * 이력 (한국 시간)
 *   ① 03-01 09:00  HQ  A  +100  ADJUST    INITIAL-STOCK
 *   ② 03-10 10:00  HQ  A   -10  OUTBOUND  SO-M1-001
 *   ③ 03-12 14:00  BR  A   +10  INBOUND   SO-M1-001  (②가 지점에 도착)
 *   ④ 03-31 23:30  HQ  B   +50  INBOUND   PO-M1-001
 *   ⑤ 04-01 00:30  HQ  A    -5  OUTBOUND  SO-M1-002  (UTC로는 03-31 15:30 -> 한국 날짜로는 04-01)
 * 부품명 (가짜 Item): A "브레이크 패드 (앞)", B "엔진오일 필터"(비활성 부품), C는 Item에 없음
 * @Transactional: 테스트가 끝나면 롤백 -> 만든 데이터는 남지 않는다.
 */
@SpringBootTest
@Transactional
class MovementControllerTest {

    private static final String URL = "/api/inventory/movements";
    private static final String HQ = "WH-HQ-905";
    private static final String BRANCH = "WH-BR-905";
    private static final String MARCH_TO_APRIL = "&from=2026-03-01&to=2026-04-30";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private WarehouseRepository warehouseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 실제 Item 서비스 대신 가짜 부품 목록을 돌려준다 (테스트에는 Item 서비스가 없다)
    @MockitoBean
    private ItemClient itemClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        given(itemClient.findAll()).willReturn(List.of(
                new ItemInfo("TEST-PART-A", "브레이크 패드 (앞)", "제동", true),
                new ItemInfo("TEST-PART-B", "엔진오일 필터", "엔진", false)));  // 비활성 부품도 Item 목록에 있다

        warehouseRepository.save(Warehouse.create(HQ, "이력조회 테스트 본사", WarehouseType.HQ, "서울", null));
        warehouseRepository.save(Warehouse.create(BRANCH, "이력조회 테스트 지점", WarehouseType.BRANCH, "서울", HQ));
        warehouseRepository.flush();  // 아래 SQL INSERT가 FK(창고 코드)를 확인하므로 창고를 먼저 DB에 반영

        // 이력은 FK로 재고 행(창고, sku)이 있어야 한다
        insertStock(HQ, "TEST-PART-A");
        insertStock(HQ, "TEST-PART-B");
        insertStock(HQ, "TEST-PART-C");
        insertStock(BRANCH, "TEST-PART-A");

        insertMovement(HQ, "TEST-PART-A", 100, "ADJUST", "INITIAL-STOCK", "SYSTEM", kst("2026-03-01T09:00"));
        insertMovement(HQ, "TEST-PART-A", -10, "OUTBOUND", "SO-M1-001", "HQ001", kst("2026-03-10T10:00"));
        insertMovement(BRANCH, "TEST-PART-A", 10, "INBOUND", "SO-M1-001", "BR001", kst("2026-03-12T14:00"));
        insertMovement(HQ, "TEST-PART-B", 50, "INBOUND", "PO-M1-001", "HQ002", kst("2026-03-31T23:30"));
        insertMovement(HQ, "TEST-PART-A", -5, "OUTBOUND", "SO-M1-002", "HQ001", "김본사", kst("2026-04-01T00:30"));
    }

    @Test
    @DisplayName("창고로 필터링하면 그 창고의 이력이 최신순으로 조회되고, 누가/언제/무엇을/왜가 내려온다")
    void getMovementsByWarehouse() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(4))                // ①②④⑤
                .andExpect(jsonPath("$.data.content[0].sku").value("TEST-PART-A"))   // ⑤ 가장 최근
                .andExpect(jsonPath("$.data.content[0].itemName").value("브레이크 패드 (앞)"))
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(HQ))
                .andExpect(jsonPath("$.data.content[0].warehouseName").value("이력조회 테스트 본사"))
                .andExpect(jsonPath("$.data.content[0].movementType").value("OUTBOUND"))
                .andExpect(jsonPath("$.data.content[0].quantityChange").value(-5))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))
                .andExpect(jsonPath("$.data.content[0].performedBy").value("HQ001"))
                .andExpect(jsonPath("$.data.content[0].performedByName").value("김본사"))
                .andExpect(jsonPath("$.data.content[0].createdAt").value("2026-04-01T00:30:00+09:00"))  // 한국 시간
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("PO-M1-001"))     // ④
                .andExpect(jsonPath("$.data.content[3].movementType").value("ADJUST"));      // ① 가장 오래됨
    }

    @Test
    @DisplayName("부품 코드는 정확히 일치로 찾고, 여러 창고의 이력이 함께 나온다 (KPI: 임의 부품의 기간 이력)")
    void searchBySku() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART-A" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4))   // ①②③⑤ (본사 + 지점)
                .andExpect(jsonPath("$.data.content[1].warehouseCode").value(BRANCH));  // ③

        // 부분 일치는 하지 않는다
        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @DisplayName("이동 사유, 출처 번호로 필터링한다 (출처 번호로는 한 주문의 출고와 지점 입고를 함께 본다)")
    void filterByTypeAndReferenceNo() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&movementTypes=OUTBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))   // ②⑤
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("SO-M1-001"));

        getMovements(Role.HQ_STAFF, "HQ", "?referenceNo=SO-M1-001" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))   // ③②
                .andExpect(jsonPath("$.data.content[0].movementType").value("INBOUND"))
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH))
                .andExpect(jsonPath("$.data.content[1].movementType").value("OUTBOUND"))
                .andExpect(jsonPath("$.data.content[1].warehouseCode").value(HQ));
    }

    @Test
    @DisplayName("기간은 한국 날짜로 해석하고 종료일을 포함한다 (UTC로 같은 날이어도 한국 날짜가 다르면 나뉜다)")
    void periodUsesKoreanDate() throws Exception {
        // ④ 03-31 23:30, ⑤ 04-01 00:30 (한국 시간). 둘 다 UTC로는 03-31
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2026-03-31&to=2026-03-31")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("PO-M1-001"));   // ④

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2026-04-01&to=2026-04-01")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"));   // ⑤

    }

    @Test
    @DisplayName("조회 기간은 시작일, 종료일을 포함해 최대 365일 (366일이면 400)")
    void periodIsAtMost365Days() throws Exception {
        // 2025-05-01 ~ 2026-04-30: 양 끝 포함 365일 -> 통과
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "&from=2025-05-01&to=2026-04-30")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4));

        // 2025-04-30 ~ 2026-04-30: 366일, 리뷰에서 재현한 2025-01-01 ~ 2026-12-15 -> 400
        for (String period : new String[]{"&from=2025-04-30&to=2026-04-30", "&from=2025-01-01&to=2026-12-15"}) {
            getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + period)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Test
    @DisplayName("기간을 보내지 않으면 최근 30일(30일 전 ~ 오늘), 페이지 크기는 50 (화면 기본값)")
    void defaultPeriodIsRecent30Days() throws Exception {
        // 실행 날짜와 관계없이 성립하도록 지금을 기준으로 넣는다 (30일 전은 날짜 단위라 시각과 상관없이 포함)
        OffsetDateTime now = OffsetDateTime.now(TimeZones.KST);
        insertMovement(HQ, "TEST-PART-C", 1, "ADJUST", "ADJ-31DAYS", "HQ001", now.minusDays(31));
        insertMovement(HQ, "TEST-PART-C", 2, "ADJUST", "ADJ-30DAYS", "HQ001", now.minusDays(30));
        insertMovement(HQ, "TEST-PART-C", 3, "ADJUST", "ADJ-RECENT", "HQ001", now.minusDays(1));

        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART-C")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(50))
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("ADJ-RECENT"))
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("ADJ-30DAYS"))
                .andExpect(jsonPath("$.data.content[0].itemName").doesNotExist());  // Item에 없는 부품은 이름 null
    }

    @Test
    @DisplayName("통합 검색: 부품 코드 부분 일치(대소문자 무시) 또는 부품명 부분 일치. %, _는 글자 그대로 찾는다")
    void keywordSearch() throws Exception {
        // 부품명 "브레이크 패드 (앞)" -> A의 이력 (본사 + 지점)
        getMovements(Role.HQ_STAFF, "HQ", "?keyword=패드" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4));   // ①②③⑤

        // 비활성 부품의 이름으로도 찾는다 (B "엔진오일 필터")
        getMovements(Role.HQ_STAFF, "HQ", "?keyword=필터" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].itemName").value("엔진오일 필터"));  // ④

        // 부품 코드 부분 일치, 대소문자 무시
        getMovements(Role.HQ_STAFF, "HQ", "?keyword=part-b" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));   // ④
        getMovements(Role.HQ_STAFF, "HQ", "?keyword=TEST-PART" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(5));

        // 다른 조건과 함께 (AND): 패드 + 출고
        getMovements(Role.HQ_STAFF, "HQ", "?keyword=패드&movementTypes=OUTBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));   // ②⑤

    }

    @Test
    @DisplayName("검색어의 LIKE 특수 문자(%, _, \\)는 글자 그대로 찾는다: 그 문자가 들어간 품번 한 건만")
    void keywordSpecialCharactersAreLiteral() throws Exception {
        // 특수 문자가 들어간 품번 3개 + 특수 문자가 없는 품번(setUp의 TEST-PART-A, B)
        // 이스케이프하지 않으면 %, _는 모든 품번과 맞아 여러 건이 나오고, \는 다른 품번(TEST%PCT)이 나온다
        String[][] cases = {
                {"%", "TEST%PCT"},
                {"_", "TEST_UND"},
                {"\\", "TEST\\BSL"},
        };
        for (String[] c : cases) {
            insertStock(HQ, c[1]);
            insertMovement(HQ, c[1], 1, "ADJUST", "ADJ-LIKE-" + c[1], "HQ001", kst("2026-03-15T10:00"));
        }

        for (String[] c : cases) {
            // get(URL + 쿼리)는 URL을 한 번 더 인코딩해서 %25가 글자 "%25"로 바인딩된다
            // -> param()으로 원문을 넘긴다 (MockMvc가 그대로 파라미터 값으로 넣는다)
            mockMvc.perform(get(URL)
                            .param("keyword", c[0])
                            .param("from", "2026-03-01")
                            .param("to", "2026-04-30")
                            .header(HttpHeaders.AUTHORIZATION, token(Role.HQ_STAFF, "HQ")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].sku").value(c[1]));
        }
    }

    @Test
    @DisplayName("컬럼 정렬: 정렬 기준과 방향을 고를 수 있고, 같은 값이면 최신순")
    void sortByColumn() throws Exception {
        // 본사 창고: ① +100 SYSTEM ADJUST, ② -10 HQ001 OUTBOUND, ④ +50 HQ002 INBOUND(B), ⑤ -5 HQ001 OUTBOUND
        String base = "?warehouseCodes=" + HQ + MARCH_TO_APRIL;
        expectOrder(base + "&sort=QUANTITY&direction=ASC", "SO-M1-001", "SO-M1-002", "PO-M1-001", "INITIAL-STOCK");
        expectOrder(base + "&sort=QUANTITY&direction=DESC", "INITIAL-STOCK", "PO-M1-001", "SO-M1-002", "SO-M1-001");
        expectOrder(base + "&sort=CREATED_AT&direction=ASC", "INITIAL-STOCK", "SO-M1-001", "PO-M1-001", "SO-M1-002");
        // 같은 부품(A)끼리는 최신순: ⑤ ② ①
        expectOrder(base + "&sort=SKU&direction=ASC", "SO-M1-002", "SO-M1-001", "INITIAL-STOCK", "PO-M1-001");
        expectOrder(base + "&sort=SKU&direction=DESC", "PO-M1-001", "SO-M1-002", "SO-M1-001", "INITIAL-STOCK");
        // 유형은 코드 글자 순 (ADJUST < INBOUND < OUTBOUND)
        expectOrder(base + "&sort=MOVEMENT_TYPE&direction=ASC", "INITIAL-STOCK", "PO-M1-001", "SO-M1-002", "SO-M1-001");
        // 담당자는 사번 순 (HQ001 < HQ002 < SYSTEM)
        expectOrder(base + "&sort=PERFORMED_BY&direction=ASC", "SO-M1-002", "SO-M1-001", "PO-M1-001", "INITIAL-STOCK");
        // 창고는 창고 코드 순 (WH-BR-905 < WH-HQ-905)
        expectOrder("?warehouseCodes=" + HQ + "," + BRANCH + "&sort=WAREHOUSE&direction=ASC" + MARCH_TO_APRIL,
                "SO-M1-001", "SO-M1-002", "PO-M1-001", "SO-M1-001", "INITIAL-STOCK");   // ③ 다음 본사 ⑤④②①
        // 방향만 보내면 일시 기준
        expectOrder(base + "&direction=ASC", "INITIAL-STOCK", "SO-M1-001", "PO-M1-001", "SO-M1-002");
    }

    @Test
    @DisplayName("같은 시각의 이력: 일시 정렬은 저장 순서도 같은 방향, 다른 기준은 나중에 저장된 이력이 먼저")
    void sameTimeOrder() throws Exception {
        // 정렬 값이 같으면 DB는 보통 저장된 자리 순서대로 돌려준다.
        // 그래서 기대하는 순서와 "반대로" 저장해야 ORDER BY에서 id가 빠졌을 때 테스트가 실패한다 (일부러 빼 보고 확인함)

        // 1) 일시 정렬: 같은 시각의 두 건. FIRST가 먼저 저장된 이력(id가 작다)
        //    기대 순서(오름차순 FIRST -> SECOND)와 반대로, id가 큰 SECOND를 먼저 넣는다
        Long firstId = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('stock_movements', 'id'))", Long.class);
        Long secondId = jdbcTemplate.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('stock_movements', 'id'))", Long.class);
        OffsetDateTime sameTime = kst("2026-05-10T10:00");
        insertMovementWithId(secondId, HQ, "TEST-PART-C", 7, "ADJ-SAME-SECOND", sameTime);
        insertMovementWithId(firstId, HQ, "TEST-PART-C", 3, "ADJ-SAME-FIRST", sameTime);
        String base = "?warehouseCodes=" + HQ + "&from=2026-05-10&to=2026-05-10";

        // 일시 오름차순 = 저장된 순서, 내림차순 = 정확히 그 반대
        expectOrder(base + "&sort=CREATED_AT&direction=ASC", "ADJ-SAME-FIRST", "ADJ-SAME-SECOND");
        expectOrder(base + "&sort=CREATED_AT&direction=DESC", "ADJ-SAME-SECOND", "ADJ-SAME-FIRST");
        // 페이지를 나눠도 겹치거나 빠지지 않는다 (size=1)
        expectOrder(base + "&sort=CREATED_AT&direction=ASC&size=1&page=0", "ADJ-SAME-FIRST");
        expectOrder(base + "&sort=CREATED_AT&direction=ASC&size=1&page=1", "ADJ-SAME-SECOND");

        // 2) 다른 기준: 부품 코드와 시각이 모두 같으면 방향과 상관없이 나중에 저장된 이력(id가 큰 쪽)이 먼저
        //    기대 순서(SECOND -> FIRST)와 반대로, FIRST부터 넣는다
        OffsetDateTime otherTime = kst("2026-05-11T10:00");
        insertMovement(HQ, "TEST-PART-B", 3, "ADJUST", "ADJ-TIE-FIRST", "HQ001", otherTime);
        insertMovement(HQ, "TEST-PART-B", 7, "ADJUST", "ADJ-TIE-SECOND", "HQ001", otherTime);
        String otherDay = "?warehouseCodes=" + HQ + "&from=2026-05-11&to=2026-05-11";
        expectOrder(otherDay + "&sort=SKU&direction=ASC", "ADJ-TIE-SECOND", "ADJ-TIE-FIRST");
        expectOrder(otherDay + "&sort=SKU&direction=DESC", "ADJ-TIE-SECOND", "ADJ-TIE-FIRST");
    }

    @Test
    @DisplayName("비활성 창고, 비활성 부품의 이력도 이름과 함께 정상 표시한다 (이력은 과거 사실)")
    void inactiveWarehouseAndItemAreShown() throws Exception {
        Warehouse branch = warehouseRepository.findByCode(BRANCH).orElseThrow();
        branch.deactivate();
        warehouseRepository.flush();

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))   // ③
                .andExpect(jsonPath("$.data.content[0].warehouseName").value("이력조회 테스트 지점"));
        getMovements(Role.HQ_STAFF, "HQ", "?sku=TEST-PART-B" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].itemName").value("엔진오일 필터"));   // 비활성 부품
    }

    @Test
    @DisplayName("Item 서비스 장애면 503 ITEM_SERVICE_UNAVAILABLE (부품명, 통합 검색에 필요)")
    void itemServiceUnavailable() throws Exception {
        given(itemClient.findAll()).willThrow(new BusinessException(ErrorCode.ITEM_SERVICE_UNAVAILABLE));

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("이동 유형을 여러 개 고르면 그 유형들의 이력이 모두 나온다 (파라미터 반복, 쉼표 구분 모두 가능)")
    void multipleMovementTypes() throws Exception {
        // 본사 창고: 입고 1건(④), 출고 2건(②⑤)
        for (String types : new String[]{"&movementTypes=INBOUND&movementTypes=OUTBOUND", "&movementTypes=INBOUND,OUTBOUND"}) {
            getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + types + MARCH_TO_APRIL)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(3))
                    .andExpect(jsonPath("$.data.content.length()").value(3))
                    .andExpect(jsonPath("$.data.content[0].referenceNo").value("SO-M1-002"))   // ⑤
                    .andExpect(jsonPath("$.data.content[1].referenceNo").value("PO-M1-001"))   // ④
                    .andExpect(jsonPath("$.data.content[2].referenceNo").value("SO-M1-001"));  // ②
        }
    }

    @Test
    @DisplayName("창고를 여러 개 고르면 그 창고들의 이력이 함께 나온다 (쉼표 구분, 파라미터 반복 모두 가능)")
    void multipleWarehouses() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + HQ + "," + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(5));   // ①~⑤ 전부

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes=" + BRANCH + "&warehouseCodes=" + HQ
                + "&movementTypes=INBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))    // ④③
                .andExpect(jsonPath("$.data.content[0].referenceNo").value("PO-M1-001"))
                .andExpect(jsonPath("$.data.content[1].referenceNo").value("SO-M1-001"));
    }

    @Test
    @DisplayName("번호 붙은 파라미터(warehouseCodes[0]=...)도 목록으로 받는다. 빈 자리가 있으면 400 (리뷰: 500 재현)")
    void indexedListParameters() throws Exception {
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[0]=" + HQ + "&movementTypes[0]=OUTBOUND" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));   // ②⑤

        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[0]=" + HQ + "&warehouseCodes[1]=" + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(5));

        // 0번이 빠지면 Spring이 그 자리를 null로 채운다 -> 400 (예전에는 NPE로 500)
        getMovements(Role.HQ_STAFF, "HQ", "?warehouseCodes[1]=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("지점 사용자는 자기 창고 이력만 조회되고, 다른 창고가 하나라도 있으면 403 FORBIDDEN")
    void branchUserSeesOwnWarehouseOnly() throws Exception {
        // 창고를 보내지 않아도 자기 창고로 고정된다
        getMovements(Role.BRANCH_STAFF, BRANCH, "?sku=TEST-PART-A" + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))   // ③만 (본사 이력 ①②⑤는 안 보임)
                .andExpect(jsonPath("$.data.content[0].warehouseCode").value(BRANCH));

        // 자기 창고를 직접 보내도 된다
        getMovements(Role.BRANCH_STAFF, BRANCH, "?warehouseCodes=" + BRANCH + MARCH_TO_APRIL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        getMovements(Role.BRANCH_MANAGER, BRANCH, "?warehouseCodes=" + HQ + MARCH_TO_APRIL)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        getMovements(Role.BRANCH_MANAGER, BRANCH, "?warehouseCodes=" + BRANCH + "," + HQ + MARCH_TO_APRIL)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("토큰이 없으면 401 UNAUTHORIZED")
    void unauthorized() throws Exception {
        mockMvc.perform(get(URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("검색 조건이 잘못되면 400 INVALID_INPUT_VALUE")
    void invalidSearchCondition() throws Exception {
        String[] queries = {
                "?from=2026-05-01&to=2026-04-30",   // 시작일 > 종료일
                "?from=2026-13-01",                 // 없는 날짜
                "?from=2026/04/01",                 // 형식 오류
                "?from=-0001-01-01",                // 0001-01-01 이전
                "?to=+10000-01-01",                 // 9999-12-31 이후
                "?to=-999999999-01-01",             // 시작일 기본값(6개월 전)을 계산할 수 없는 날짜
                "?movementTypes=XX",                // 없는 유형
                "?movementTypes=INBOUND,XX",        // 하나라도 없는 유형
                "?movementTypes[1]=INBOUND",        // 0번 자리가 비어 있다 (Spring이 null로 채움)
                "?page=-1", "?size=0", "?size=101",
                "?page=107374183&size=20",          // page * size > 2147483647
                "?keyword=" + "가".repeat(101),     // 검색어 100자 초과
                "?sort=ITEM_NAME",                  // 없는 정렬 기준 (부품명 정렬은 지원하지 않는다)
                "?direction=UP"                     // 없는 정렬 방향
        };
        for (String query : queries) {
            getMovements(Role.HQ_STAFF, "HQ", query)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT_VALUE"));
        }
    }

    // ===== 도우미 =====

    // 조회 결과의 처리 번호(referenceNo) 순서 확인
    private void expectOrder(String query, String... referenceNos) throws Exception {
        ResultActions result = getMovements(Role.HQ_STAFF, "HQ", query)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(referenceNos.length));
        for (int i = 0; i < referenceNos.length; i++) {
            result.andExpect(jsonPath("$.data.content[" + i + "].referenceNo").value(referenceNos[i]));
        }
    }

    private ResultActions getMovements(Role role, String tenancyCode, String query) throws Exception {
        return mockMvc.perform(get(URL + query).header(HttpHeaders.AUTHORIZATION, token(role, tenancyCode)));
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

    // "2026-03-01T09:00" -> 한국 시간 시각
    private static OffsetDateTime kst(String localDateTime) {
        return OffsetDateTime.parse(localDateTime + ":00+09:00");
    }

    private void insertStock(String warehouseCode, String sku) {
        jdbcTemplate.update("""
                INSERT INTO stocks (sku, warehouse_code, current_stock, reserved_stock, safety_stock)
                VALUES (?, ?, 0, 0, 0)
                """, sku, warehouseCode);
    }

    // id를 정해서 넣는 조정 이력 (같은 시각 정렬 테스트용). id는 시퀀스에서 받은 값이라 다른 이력과 겹치지 않는다
    private void insertMovementWithId(Long id, String warehouseCode, String sku, int quantityChange,
                                      String referenceNo, OffsetDateTime createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (id, sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by, created_at)
                VALUES (?, ?, ?, ?, 'ADJUST', ?, 'HQ001', ?)
                """, id, sku, warehouseCode, quantityChange, referenceNo, createdAt);
    }

    // 이력 직접 생성 (기록 시각을 정해서 넣기 위해 SQL로)
    private void insertMovement(String warehouseCode, String sku, int quantityChange, String movementType,
                                String referenceNo, String performedBy, OffsetDateTime createdAt) {
        insertMovement(warehouseCode, sku, quantityChange, movementType, referenceNo, performedBy, null, createdAt);
    }

    private void insertMovement(String warehouseCode, String sku, int quantityChange, String movementType,
                                String referenceNo, String performedBy, String performedByName,
                                OffsetDateTime createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_movements
                    (sku, warehouse_code, quantity_change, movement_type, reference_no, performed_by,
                     performed_by_name, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, sku, warehouseCode, quantityChange, movementType, referenceNo, performedBy,
                performedByName, createdAt);
    }
}
