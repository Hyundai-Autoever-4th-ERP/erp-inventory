package erp.inventory.warehouse.presentation;

import erp.inventory.global.auth.AuthUser;
import erp.inventory.global.auth.LoginUser;
import erp.inventory.global.auth.Role;
import erp.inventory.global.response.ApiResponse;
import erp.inventory.warehouse.application.WarehouseService;
import erp.inventory.warehouse.application.dto.WarehouseCreateRequest;
import erp.inventory.warehouse.application.dto.WarehouseResponse;
import java.util.List;

import erp.inventory.warehouse.application.dto.WarehouseUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/*
 * 창고 API 컨트롤러.
 */
@RestController                                 // 반환값을 JSON으로 변환해 응답 본문에 담는다.
@RequestMapping("/api/inventory/warehouses")    // 이 클래스의 모든 API 공통 경로
@RequiredArgsConstructor                        // 생성자 주입
public class WarehouseController {

    private final WarehouseService warehouseService;

    // W1. 창고 등록: POST /api/inventory/warehouses (HQ_MANAGER 전용)
    @Operation(summary = "창고 등록", description = "HQ_MANAGER만 호출할 수 있다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "등록 성공"),
            // content = @Content : 에러 응답에 성공 스키마(창고 정보)가 잘못 표시되지 않도록 비워둔다.
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                    description = "요청 값 오류(INVALID_INPUT_VALUE) 또는 공급 창고 규칙 위반(INVALID_SUPPLY_WAREHOUSE)",
                    content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                    description = "토큰 없음/형식 오류(UNAUTHORIZED)",
                    content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
                    description = "HQ_MANAGER가 아님(FORBIDDEN)",
                    content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
                    description = "이미 사용 중인 창고 코드(DUPLICATE_WAREHOUSE_CODE)",
                    content = @Content)
    })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)  // 성공 시 200이 아니라 201 Created
    public ApiResponse<WarehouseResponse> createWarehouse(
            @LoginUser(roles = Role.HQ_MANAGER) AuthUser loginUser,  // 권한 검사용 (HQ_MANAGER가 아니면 403)
            @Valid @RequestBody WarehouseCreateRequest request) {    // JSON 본문 -> DTO 변환 + 검증
        return ApiResponse.success(warehouseService.createWarehouse(request));
    }

    // W2. 창고 목록 조회: GET /api/inventory/warehouses
    @GetMapping
    public ApiResponse<List<WarehouseResponse>> getWarehouses() {
        return ApiResponse.success(warehouseService.getWarehouses());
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

    // W4. 창고 수정, 비활성화: PATCH /api/inventory/warehouses/{warehouseId} (HQ_MANAGER 전용)
    @Operation(summary = "창고 수정, 비활성화", description = "HQ_MANAGER만 호출할 수 있다. 보낸 필드만 변경한다.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "수정 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "요청 값 오류(INVALID_INPUT_VALUE, INVALID_TYPE_VALUE) 또는 공급 창고 규칙 위반(INVALID_SUPPLY_WAREHOUSE)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "토큰 없음/형식 오류(UNAUTHORIZED)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "HQ_MANAGER가 아님(FORBIDDEN)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "존재하지 않는 창고(WAREHOUSE_NOT_FOUND)", content = @Content),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "활성 지점에 공급 중인 창고 비활성화(WAREHOUSE_IN_USE)", content = @Content)
    })
    @PatchMapping("/{warehouseId}")  // 성공 시 기본값 200 OK (새로 만든 게 아니므로 201 아님)
    public ApiResponse<WarehouseResponse> updateWarehouse(
            @LoginUser(roles = Role.HQ_MANAGER) AuthUser loginUser,   // 1. 권한 검사 (가장 먼저)
            @PathVariable Long warehouseId,                           // 2. URL의 창고 ID (숫자가 아니면 400)
            @Valid @RequestBody WarehouseUpdateRequest request) {     // 3. 본문 변환 + 검증
        return ApiResponse.success(warehouseService.updateWarehouse(warehouseId, request));
    }
}
