package cn.chainstore.ops.closing;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

final class IssueDeadline {
    static final int MIN_SLA_HOURS = 1;
    static final int MAX_SLA_HOURS = 720;

    private IssueDeadline() {}

    static OffsetDateTime timestamp(Clock clock) {
        // PostgreSQL 以微秒保存时间，统一 SQL 与 Java 判断超时的精度。
        return clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    static boolean isOverdue(OffsetDateTime dueAt, OffsetDateTime at) {
        return dueAt != null && at.isAfter(dueAt);
    }

    static long overdueMinutes(OffsetDateTime dueAt, OffsetDateTime at) {
        return isOverdue(dueAt, at) ? Duration.between(dueAt, at).toMinutes() : 0;
    }
}
