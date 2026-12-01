package erp.inventory.warehouse.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/*
 * 창고 유형.
 * DB에는 enum 이름 그대로('HQ', 'BRANCH') 저장된다. (Warehouse의 @Enumerated(STRING))
 * description은 화면 표시용 한글 이름이며 DB와는 무관하다.
 */
@Getter                     // getDescription() 생성
@RequiredArgsConstructor    // final 필드(description)를 받는 생성자 생성 -> HQ("본사")가 가능해짐
public enum WarehouseType {

    HQ("본사"),     // 본사 창고
    BRANCH("지점"); // 지점 창고

    private final String description;
}
