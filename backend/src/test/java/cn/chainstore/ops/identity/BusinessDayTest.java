package cn.chainstore.ops.identity;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class BusinessDayTest {
    private final IdentityService service = new IdentityService(mock(IdentityMapper.class));
    private final Store store = new Store("store", "org", "门店", "Asia/Shanghai", LocalTime.of(6, 0));

    @Test
    void cutoffUsesStoreLocalTime() {
        assertEquals(LocalDate.of(2026, 12, 9), service.businessDate(store, Instant.parse("2026-12-09T21:59:59Z")));
        assertEquals(LocalDate.of(2026, 12, 10), service.businessDate(store, Instant.parse("2026-12-09T22:00:00Z")));
    }

    @Test
    void businessDateDoesNotGoBackDuringClockChange() {
        Store eastern = new Store("eastern", "org", "门店", "America/New_York", LocalTime.of(1, 30));
        assertEquals(LocalDate.of(2026, 10, 31), service.businessDate(eastern, Instant.parse("2026-11-01T05:29:59Z")));
        assertEquals(LocalDate.of(2026, 11, 1), service.businessDate(eastern, Instant.parse("2026-11-01T06:15:00Z")));
    }

    @Test
    void deadlineFallsOnNextCalendarDayForOvernightAndPreCutoffShifts() {
        LocalDate businessDate = LocalDate.of(2026, 12, 9);
        Shift night = new Shift("night", store.id(), "夜班", LocalTime.of(17, 0), LocalTime.of(0, 30));
        Shift preCutoff = new Shift("pre-cutoff", store.id(), "凌晨班", LocalTime.of(1, 0), LocalTime.of(4, 0));
        assertEquals(OffsetDateTime.parse("2026-12-10T00:30:00+08:00"), service.dueAt(store, businessDate, night));
        assertEquals(OffsetDateTime.parse("2026-12-10T04:00:00+08:00"), service.dueAt(store, businessDate, preCutoff));
    }

    @Test
    void openingDeadlineFollowsShiftStartWithinBusinessDay() {
        LocalDate businessDate = LocalDate.of(2026, 12, 9);
        Shift cutoff = new Shift("cutoff", store.id(), "早班", LocalTime.of(6, 0), LocalTime.of(14, 0));
        Shift preCutoff = new Shift("pre-cutoff", store.id(), "凌晨班", LocalTime.of(5, 30), LocalTime.of(13, 30));
        assertEquals(OffsetDateTime.parse("2026-12-09T06:00:00+08:00"), service.shiftStartAt(store, businessDate, cutoff));
        assertEquals(OffsetDateTime.parse("2026-12-10T05:30:00+08:00"), service.shiftStartAt(store, businessDate, preCutoff));
    }
}
