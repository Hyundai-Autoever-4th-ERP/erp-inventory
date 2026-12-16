package erp.inventory.warehouse.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import erp.inventory.warehouse.application.dto.WarehouseSearchRequest;
import erp.inventory.warehouse.application.dto.WarehouseUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/*
 * 창고 API 컨트롤러.
 */
@RestController                                 // 반환값을 JSON으로 변환해 응답 본문에 담는다.
@RequestMapping("/api/inventory/warehouses")    // 이 클래스의 모든 API 공통 경로
@RequiredArgsConstructor                        // 생성자 주입
public class WarehouseController {

    private final WarehouseService warehouseService;

    // W1. 창고 등록: POST /api/inventory/warehouses (ADMIN, HQ_MANAGER 전용)
    @Operation(summary = "창고 등록", description = """
            ADMIN, HQ_MANAGER만 호출할 수 있다.
            - code: 영문, 숫자, 하이픈(-)만 (공백 불가). name: 50자 이내, address: 200자 이내
            - 이미 있는 코드는 400 DUPLICATE_WAREHOUSE_CODE (화면은 코드 입력 칸 아래에 에러 표시)
            """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "등록 성공"),
            // content = @Content : 에러 응답에 성공 스키마(창고 정보)가 잘못 표시되지 않도록 비워둔다.
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                    description = "요청 값 오류(INVALID_INPUT_VALUE), 공급 창고 규칙 위반(INVALID_SUPPLY_WAREHOUSE), 이미 사용 중인 코드(DUPLICATE_WAREHOUSE_CODE)",
                    content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                    description = "토큰 없음/형식 오류(UNAUTHORIZED)",
                    content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
                    description = "ADMIN, HQ_MANAGER가 아님(FORBIDDEN)",
                    content = @Content)
    })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)  // 성공 시 200이 아니라 201 Created
    public ApiResponse<WarehouseResponse> createWarehouse(
            @LoginUser(roles = {Role.ADMIN, Role.HQ_MANAGER}) AuthUser loginUser,  // 권한 검사용 (ADMIN, HQ_MANAGER가 아니면 403)
            @Valid @RequestBody WarehouseCreateRequest request) {    // JSON 본문 -> DTO 변환 + 검증
        return ApiResponse.success(warehouseService.createWarehouse(request));
    }

    // W2. 창고 목록 조회: GET /api/inventory/warehouses
    @Operation(summary = "창고 목록 조회", description = """
            창고 관리 화면의 목록. 모든 조건은 선택이고, 아무것도 보내지 않으면 전체 창고를 코드 순으로 응답한다.
            - keyword: 창고명 또는 창고 코드 부분 일치 (대소문자 무시, 최대 50자)
            - type: HQ(본사) / BRANCH(지점, 화면의 DEALER). active: true(활성) / false(비활성)
            - sort(CODE, NAME, TYPE, SUPPLY_WAREHOUSE, ACTIVE) + direction. 같은 값이면 창고 코드 순
            - 페이지를 나누지 않고 배열로 응답한다 (창고 수가 적어 화면에서 50개씩 나눠 보여준다)
            """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                    description = "검색 조건 오류: keyword 50자 초과, 없는 type, sort, direction, 불리언이 아닌 active(INVALID_INPUT_VALUE)",
                    content = @Content)
    })
    @GetMapping
    public ApiResponse<List<WarehouseResponse>> getWarehouses(
            @ParameterObject @Valid @ModelAttribute WarehouseSearchRequest request) {  // 쿼리 파라미터 -> record + 검증
        return ApiResponse.success(warehouseService.getWarehouses(request));
    }

    // W3. 창고 상세 조회: GET /api/inventory/warehouses/{warehouseId}
    @Operation(summary = "창고 상세 조회")
    @ApiResponses({
            // @io.swagger...ApiResponse처럼 길게 쓴 이유:
            // 래퍼 ApiResponse와 이름이 같아서, Swagger쪽은 패키지 이름까지 붙여 구분한 것.
            // Swagger쪽을 import하면 반환 타입의 ApiResponse가 꼬인다.
            //
            // 200에 content를 안 쓴 이유:
            // springdoc이 반환 타입(ApiResponse<WarehouseResponse>)에서 스키마를 자동으로 채워준다.
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "400",
                    description = "숫자가 아닌 창고 ID",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = """
                                    {"success": false, "data": null,
                                    "error": {"code": "INVALID_TYPE_VALUE",
                                    "message": "요청 값의 형식이 올바르지 않습니다."}}
                                    """))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "존재하지 않는 창고",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = """
                                    {"success": false, "data": null,
                                    "error": {"code": "WAREHOUSE_NOT_FOUND",
                                    "message": "창고를 찾을 수 없습니다."}}
                                    """)))
    })
    @GetMapping("/{warehouseId}")
    public ApiResponse<WarehouseResponse> getWarehouse(@PathVariable Long warehouseId) { // URL의 {warehouseId} 값을 받음
        return ApiResponse.success(warehouseService.getWarehouse(warehouseId));
    }

    // W4. 창고 수정, 비활성화: PATCH /api/inventory/warehouses/{warehouseId} (ADMIN, HQ_MANAGER 전용)
    @Operation(summary = "창고 수정, 비활성화", description = """
            ADMIN, HQ_MANAGER만 호출할 수 있다. 보낸 필드만 변경한다. (코드, 유형은 바꿀 수 없다)
            - name: 50자 이내, address: 200자 이내
            - 비활성화해도 재고는 남고 조회할 수 있다. 입고, 출고, 조정, 안전재고 설정은 비활성 창고를 거절한다
            - 활성 지점에 공급 중인 창고, 마지막 활성 본사 창고는 비활성화할 수 없다 (409)
            """)
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "수정 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류(INVALID_INPUT_VALUE, INVALID_TYPE_VALUE) 또는 공급 창고 규칙 위반(INVALID_SUPPLY_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "ADMIN, HQ_MANAGER가 아님(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "존재하지 않는 창고(WAREHOUSE_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "활성 지점에 공급 중인 창고 비활성화(WAREHOUSE_IN_USE), 마지막 활성 본사 창고 비활성화(LAST_ACTIVE_HQ_WAREHOUSE)", content = @Content)
    })
    @PatchMapping("/{warehouseId}")  // 성공 시 기본값 200 OK (새로 만든 게 아니므로 201 아님)
    public ApiResponse<WarehouseResponse> updateWarehouse(
            @LoginUser(roles = {Role.ADMIN, Role.HQ_MANAGER}) AuthUser loginUser,   // 1. 권한 검사 (가장 먼저)
            @PathVariable Long warehouseId,                           // 2. URL의 창고 ID (숫자가 아니면 400)
            @Valid @RequestBody WarehouseUpdateRequest request) {     // 3. 본문 변환 + 검증
        return ApiResponse.success(warehouseService.updateWarehouse(warehouseId, request));
    }
}
