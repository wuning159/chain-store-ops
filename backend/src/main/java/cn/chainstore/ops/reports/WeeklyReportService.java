package cn.chainstore.ops.reports;

import static cn.chainstore.ops.common.ApiException.badRequest;
import static cn.chainstore.ops.common.ApiException.forbidden;
import static cn.chainstore.ops.reports.WeeklyReportApi.*;

import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import cn.chainstore.ops.identity.Store;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class WeeklyReportService {
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int DAYS_PER_WEEK = DayOfWeek.values().length;
    private static final int RECURRING_LIMIT = 10;
    private final WeeklyReportMapper mapper;
    private final IdentityService identity;
    private final Clock clock;

    WeeklyReportService(WeeklyReportMapper mapper, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WeeklyReport weekly(Account actor, LocalDate requestedDate, String storeId) {
        if (actor.role() != Role.HQ && actor.role() != Role.MANAGER) {
            throw forbidden("只有总部和店长可以查看门店周报");
        }
        Store selected = storeId == null ? null : identity.requireStore(actor, storeId);
        var visibleStores = identity.visibleStores(actor);
        var scope = selected == null ? visibleStores : List.of(selected);
        var scopeStoreId = selected != null ? selected.id() : actor.storeId();

        // PostgreSQL 以微秒保存时间，同一次周报用同一口径判断截止状态。
        var asOf = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        LocalDate day = requestedDate != null ? requestedDate : currentBusinessDate(scope, asOf.toInstant());
        if (day.getYear() < 1 || day.getYear() > 9999) {
            throw badRequest("营业日年份超出有效范围");
        }
        var weekStart = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var weekEnd = weekStart.plusDays(DAYS_PER_WEEK - 1);

        var byDate = new HashMap<LocalDate, Stats>();
        var byStoreId = new HashMap<String, Stats>();
        Stats summary = Stats.ZERO;
        for (var row : mapper.dailyStores(actor.organizationId(), scopeStoreId, weekStart, weekEnd, asOf)) {
            var stats = row.stats();
            summary = summary.plus(stats);
            byDate.merge(row.businessDate(), stats, Stats::plus);
            byStoreId.merge(row.storeId(), stats, Stats::plus);
        }

        var stores = visibleStores.stream().map(store -> new StoreChoice(store.id(), store.name())).toList();
        var byStore = scope.stream()
            .map(store -> new StoreStats(store.id(), store.name(), byStoreId.getOrDefault(store.id(), Stats.ZERO)))
            .sorted(Comparator.comparingLong((StoreStats store) -> store.stats().missedCount()).reversed()
                .thenComparing(Comparator.comparingLong((StoreStats store) -> store.stats().lateCount()).reversed())
                .thenComparing(StoreStats::storeName).thenComparing(StoreStats::storeId))
            .toList();

        var daily = new ArrayList<DayStats>(DAYS_PER_WEEK);
        for (var date = weekStart; !date.isAfter(weekEnd); date = date.plusDays(1)) {
            daily.add(new DayStats(date, byDate.getOrDefault(date, Stats.ZERO)));
        }
        var recurring = mapper.recurring(actor.organizationId(), scopeStoreId, weekStart, weekEnd, RECURRING_LIMIT);
        return new WeeklyReport(weekStart, weekEnd, asOf, stores, summary, byStore, daily, recurring);
    }

    private LocalDate currentBusinessDate(List<Store> scope, Instant at) {
        return scope.isEmpty() ? at.atZone(DEFAULT_ZONE).toLocalDate() : identity.businessDate(scope.getFirst(), at);
    }
}
