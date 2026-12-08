package erp.inventory.warehouse.application.dto;

import erp.inventory.warehouse.domain.Warehouse;
import erp.inventory.warehouse.domain.WarehouseType;

/*
 * 창고 조회 응답 DTO.
 * record는 필드, 생성자, getter(id(), code() ...), equals/hashCode/toString을 자동으로 만들어준다.
 * 값이 한 번 만들어지면 바뀌지 않아서(불변) 응답 데이터를 담기에 알맞다.
 */
public record WarehouseResponse (
        Long id,
        String code,
        String name,
        WarehouseType type,         // JSON에는 "HQ" / "BRANCH" 문자열로 나간다.
        String address,
        String supplyWarehouseCode, // 본사 창고는 null
        boolean active
) {

    // 엔티티 -> DTO 변환. 변환 책임을 DTO가 가지면 서비스 코드가 간결해진다.
    public static WarehouseResponse from(Warehouse warehouse) {
        return new WarehouseResponse(
                warehouse.getId(),
                warehouse.getCode(),
                warehouse.getName(),
                warehouse.getType(),
                warehouse.getAddress(),
                warehouse.getSupplyWarehouseCode(),
                warehouse.isActive()
        );
    }
}
