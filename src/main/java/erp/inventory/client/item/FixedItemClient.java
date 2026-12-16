package erp.inventory.client.item;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/*
 * local 프로필용 고정 부품 데이터. 내 PC에는 Item 서비스가 없으므로 Item의 시드 데이터(master.sql)와 같은 값을 돌려준다.
 * 실행: IntelliJ 실행 설정의 Active profiles에 local (또는 SPRING_PROFILES_ACTIVE=local ./gradlew bootRun)
 */
@Component
@Profile("local")
public class FixedItemClient implements ItemClient {

    private static final List<ItemInfo> ITEMS = List.of(
            item("ENG-OIL-5W30-1L", "엔진오일 5W-30 1L", "엔진/오일", true),
            item("ENG-OIL-5W30-4L", "엔진오일 5W-30 4L", "엔진/오일", true),
            item("ENG-OIL-0W20-4L", "엔진오일 0W-20 4L", "엔진/오일", true),
            item("ENG-OIL-15W40-4L", "엔진오일 15W-40 4L", "엔진/오일", false),
            item("MIS-OIL-ATF-4L", "미션오일 ATF 4L", "엔진/오일", true),
            item("GEAR-OIL-75W90-1L", "기어오일 75W-90 1L", "엔진/오일", true),
            item("OIL-FLT-001", "오일필터", "엔진/필터", true),
            item("AIR-FLT-002", "에어필터", "엔진/필터", true),
            item("CAB-FLT-003", "캐빈필터", "엔진/필터", true),
            item("FUEL-FLT-004", "연료필터", "엔진/필터", true),
            item("SPK-PLG-IRD-04", "스파크플러그 이리듐 4P", "점화", true),
            item("SPK-PLG-PLT-04", "스파크플러그 백금 4P", "점화", true),
            item("IGN-COIL-V6-01", "점화코일 V6 엔진용", "점화", true),
            item("PLG-CBL-SET-01", "플러그케이블 세트", "점화", true),
            item("BRK-PAD-FR-001", "브레이크 패드 (전륜)", "제동", true),
            item("BRK-PAD-RR-001", "브레이크 패드 (후륜)", "제동", true),
            item("BRK-DSC-FR-001", "브레이크 디스크 (전륜)", "제동", true),
            item("BRK-DSC-RR-001", "브레이크 디스크 (후륜)", "제동", true),
            item("BRK-CAL-FR-001", "브레이크 캘리퍼 (전륜)", "제동", true),
            item("BRK-FLU-DOT4-1L", "브레이크 액 DOT4 1L", "제동", true),
            item("CLT-DSK-MED-01", "클러치 디스크 (중형)", "동력전달", true),
            item("CLT-CVR-MED-01", "클러치 커버 (중형)", "동력전달", true),
            item("TIM-BLT-V6-02", "타이밍벨트 V6 엔진용", "동력전달", true),
            item("CV-JNT-FR-01", "CV조인트 (전륜)", "동력전달", true),
            item("DRV-SHF-RR-01", "드라이브샤프트 (후륜)", "동력전달", true),
            item("SHK-ABS-FR-11", "쇼크업소버 (전륜)", "현가·조향", true),
            item("SHK-ABS-RR-11", "쇼크업소버 (후륜)", "현가·조향", true),
            item("SPR-COL-FR-01", "스프링 (전륜)", "현가·조향", true),
            item("TIE-ROD-LH-01", "타이로드 (좌)", "현가·조향", true),
            item("STB-LNK-FR-01", "스태빌라이저 링크 (전륜)", "현가·조향", true),
            item("BAT-12V-60", "배터리 12V 60Ah", "전장", true),
            item("BAT-12V-80", "배터리 12V 80Ah", "전장", true),
            item("HLT-LED-LH-01", "헤드라이트 LED (좌)", "전장", true),
            item("TLT-LED-LH-01", "테일램프 LED (좌)", "전장", true),
            item("RLY-12V-30A-01", "릴레이 12V 30A", "전장", true),
            item("O2-SNS-UP-01", "산소센서 (상류)", "전장", true),
            item("WPR-BLD-24", "와이퍼 블레이드 24인치", "외장·기타", true),
            item("WPR-BLD-20", "와이퍼 블레이드 20인치", "외장·기타", true),
            item("WPR-BLD-22", "와이퍼 블레이드 22인치", "외장·기타", false),
            item("TIR-205-55-16", "타이어 205/55 R16", "외장·기타", true),
            item("TIR-225-45-17", "타이어 225/45 R17", "외장·기타", true),
            item("WSH-FLU-2L", "워셔액 2L", "외장·기타", true)
    );

    @Override
    public long countActive() {
        return ITEMS.stream().filter(ItemInfo::active).count();
    }

    @Override
    public List<ItemInfo> findAll() {
        return ITEMS;
    }

    @Override
    public Optional<ItemInfo> findBySku(String sku) {
        return ITEMS.stream().filter(item -> item.sku().equals(sku)).findFirst();
    }

    private static ItemInfo item(String sku, String name, String category, boolean active) {
        return new ItemInfo(sku, name, category, active);
    }
}
