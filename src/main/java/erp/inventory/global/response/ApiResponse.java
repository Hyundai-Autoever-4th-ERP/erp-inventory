package erp.inventory.global.response;

import erp.inventory.global.exception.ErrorResponse;

/*
 * 모든 API 응답을 감싸는 공통 래퍼.
 * 성공: {"success": true, "data": {...}, "error": null}
 * 실패: {"success": false, "data": null, "error": {"code": "...", "message": "..."}}
 *
 * <T>: data에 들어갈 타입. 목록이면 List<WarehouseResponse>, 단건이면 WarehouseResponse
 */
public record ApiResponse<T>(boolean success, T data, ErrorResponse error) {

    // 성공 응답: data만 채운다.
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, data, null);
    }

    // 실패 응답: error만 채운다. data는 없으므로 타입은 Void
    public static ApiResponse<Void> fail(ErrorResponse error) {
        return new ApiResponse<>(false, null, error);
    }
}
