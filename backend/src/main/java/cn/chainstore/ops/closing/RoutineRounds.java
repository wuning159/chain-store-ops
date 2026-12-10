package cn.chainstore.ops.closing;

import static cn.chainstore.ops.common.ApiException.badRequest;

import cn.chainstore.ops.identity.Store;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

final class RoutineRounds {
    static final int MAX_ROUNDS = 12;
    private static final long NANOS_PER_DAY = LocalTime.MAX.toNanoOfDay() + 1;

    private RoutineRounds() {}

    record TimeWindow(@NotBlank(message = "请输入巡检轮次名称") @Size(max = 60) String name,
                      @NotNull(message = "请选择巡检开始时间") LocalTime startsAt,
                      @NotNull(message = "请选择巡检截止时间") LocalTime endsAt) {}

    record Timestamps(OffsetDateTime availableAt, OffsetDateTime dueAt) {}

    static List<TimeWindow> validate(Store store, List<TimeWindow> windows) {
        if (windows == null || windows.isEmpty()) {
            throw badRequest("请至少配置一轮巡检");
        }
        var cutoff = store.businessDayStart();
        var ordered = windows.stream()
            .map(window -> new TimeWindow(window.name().strip(), window.startsAt(), window.endsAt()))
            .sorted(Comparator.comparingLong(window -> offset(cutoff, window.startsAt())))
            .toList();
        var names = new HashSet<String>();
        long previousEnd = 0;
        for (var window : ordered) {
            if (!names.add(window.name())) {
                throw badRequest("同一计划的巡检轮次名称不能重复");
            }
            requireMinutePrecision(window.startsAt());
            requireMinutePrecision(window.endsAt());
            long start = offset(cutoff, window.startsAt());
            long end = endOffset(cutoff, window.endsAt());
            if (window.startsAt().equals(window.endsAt()) || start >= end) {
                throw badRequest("巡检开始和截止时间必须按先后顺序落在同一营业日内");
            }
            if (start < previousEnd) {
                throw badRequest("同一计划的巡检轮次不能重叠");
            }
            previousEnd = end;
        }
        return ordered;
    }

    static Timestamps timestamps(Store store, LocalDate date, LocalTime startsAt, LocalTime endsAt) {
        var cutoff = store.businessDayStart();
        var zone = ZoneId.of(store.zoneId());
        var startOfDay = date.atTime(cutoff);
        var dayStart = startOfDay.atZone(zone).toInstant();
        var dayEnd = startOfDay.plusDays(1).atZone(zone).toInstant();
        var start = occurrence(startOfDay.plusNanos(offset(cutoff, startsAt)), zone, dayStart, dayEnd);
        var end = occurrence(startOfDay.plusNanos(endOffset(cutoff, endsAt)), zone, dayStart, dayEnd);
        return new Timestamps(start, end);
    }

    private static OffsetDateTime occurrence(LocalDateTime time, ZoneId zone, Instant dayStart, Instant dayEnd) {
        var transition = zone.getRules().getTransition(time);
        // 夏令时跳过的时刻统一落在跳转完成的瞬间，避免两个相邻时段的先后顺序颠倒。
        var instant = transition != null && transition.isGap() ? transition.getInstant() : time.atZone(zone).toInstant();
        if (instant.isBefore(dayStart)) {
            instant = dayStart;
        } else if (instant.isAfter(dayEnd)) {
            instant = dayEnd;
        }
        return instant.atZone(zone).toOffsetDateTime();
    }

    private static void requireMinutePrecision(LocalTime time) {
        if (time.getSecond() != 0 || time.getNano() != 0) {
            throw badRequest("巡检时间须精确到分钟");
        }
    }

    private static long offset(LocalTime cutoff, LocalTime time) {
        return Math.floorMod(time.toNanoOfDay() - cutoff.toNanoOfDay(), NANOS_PER_DAY);
    }

    private static long endOffset(LocalTime cutoff, LocalTime time) {
        return time.equals(cutoff) ? NANOS_PER_DAY : offset(cutoff, time);
    }
}
