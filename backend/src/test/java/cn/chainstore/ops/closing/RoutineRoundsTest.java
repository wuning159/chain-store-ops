package cn.chainstore.ops.closing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.chainstore.ops.closing.RoutineRounds.TimeWindow;
import cn.chainstore.ops.common.ApiException;
import cn.chainstore.ops.identity.Store;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class RoutineRoundsTest {
    private static final Store STANDARD = new Store("store", "chain", "测试店", "Asia/Shanghai", LocalTime.of(6, 0));
    private static final LocalDate DAY = LocalDate.parse("2026-12-10");

    @Test
    void sortsByBusinessDayAndAllowsTheNextCutoffAsDeadline() {
        var beforeClose = window("跨午夜", "23:45", "00:15");
        var last = window("营业日结束", "05:30", "06:00");
        var first = window("午市", "11:00", "11:30");
        assertEquals(List.of(first, beforeClose, last), RoutineRounds.validate(STANDARD, List.of(last, beforeClose, first)));

        var overnight = RoutineRounds.timestamps(STANDARD, DAY, beforeClose.startsAt(), beforeClose.endsAt());
        assertEquals(OffsetDateTime.parse("2026-12-10T23:45:00+08:00"), overnight.availableAt());
        assertEquals(OffsetDateTime.parse("2026-12-11T00:15:00+08:00"), overnight.dueAt());
        var deadline = RoutineRounds.timestamps(STANDARD, DAY, last.startsAt(), last.endsAt());
        assertEquals(OffsetDateTime.parse("2026-12-11T06:00:00+08:00"), deadline.dueAt());
    }

    @Test
    void rejectsAmbiguousRoundNamesAndInvalidWindows() {
        assertThrows(ApiException.class, () -> RoutineRounds.validate(STANDARD,
            List.of(window("午市", "11:00", "11:30"), window(" 午市 ", "12:00", "12:30"))));
        assertThrows(ApiException.class, () -> RoutineRounds.validate(STANDARD,
            List.of(window("第一轮", "23:45", "00:30"), window("第二轮", "00:15", "00:45"))));
        assertThrows(ApiException.class, () -> RoutineRounds.validate(STANDARD, List.of(window("跨营业日", "05:45", "06:15"))));
    }

    @Test
    void normalizesSkippedWallTimesWithoutInvertingTheWindow() {
        var store = new Store("store", "chain", "测试店", "America/New_York", LocalTime.MIDNIGHT);
        var date = LocalDate.parse("2026-03-08");
        var startsInGap = RoutineRounds.timestamps(store, date, LocalTime.of(2, 45), LocalTime.of(3, 15));
        assertEquals(OffsetDateTime.parse("2026-03-08T03:00:00-04:00"), startsInGap.availableAt());
        assertEquals(OffsetDateTime.parse("2026-03-08T03:15:00-04:00"), startsInGap.dueAt());
        var entirelySkipped = RoutineRounds.timestamps(store, date, LocalTime.of(2, 15), LocalTime.of(2, 30));
        assertEquals(startsInGap.availableAt(), entirelySkipped.availableAt());
        assertEquals(entirelySkipped.availableAt(), entirelySkipped.dueAt());
    }

    private static TimeWindow window(String name, String startsAt, String endsAt) {
        return new TimeWindow(name, LocalTime.parse(startsAt), LocalTime.parse(endsAt));
    }
}
