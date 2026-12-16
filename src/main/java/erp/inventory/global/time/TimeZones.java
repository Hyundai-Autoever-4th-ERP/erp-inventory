package erp.inventory.global.time;

import java.time.ZoneId;

/*
 * 서비스에서 쓰는 시간대.
 * DB에는 시간대와 무관한 시점(Instant, TIMESTAMPTZ)으로 저장하고,
 * 사용자가 보는 날짜(조회 기간)와 응답 시각은 한국 시간으로 해석한다.
 */
public final class TimeZones {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private TimeZones() {
    }
}
