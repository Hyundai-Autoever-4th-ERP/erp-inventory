package erp.inventory.warehouse.presentation;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/*
 * 창고 API를 HTTP 요청/응답 수준에서 검증한다.
 */
@SpringBootTest
class WarehouseControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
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
}
