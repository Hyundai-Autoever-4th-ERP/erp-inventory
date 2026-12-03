package erp.inventory.warehouse.presentation;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
                .andExpect(jsonPath("$").isArray())                       // 응답이 배열 [ ... ]
                .andExpect(jsonPath("$[*].code", hasItem("WH-HQ-001")))   // 코드 중에 WH-HQ-001이 있다
                .andExpect(jsonPath("$[0].type").exists());               // 첫 항목에 type 필드가 있다
    }
}
