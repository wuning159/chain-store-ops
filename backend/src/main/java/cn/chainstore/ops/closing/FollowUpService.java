package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;
import static cn.chainstore.ops.closing.FollowUpApi.*;
import static cn.chainstore.ops.common.ApiException.*;

import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FollowUpService {
    private static final int PAGE_SIZE = 30;
    private final FollowUpMapper mapper;
    private final IdentityService identity;
    private final Clock clock;

    FollowUpService(FollowUpMapper mapper, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Board board(Account actor, String storeId, IssueStatus status, boolean overdueOnly, int page) {
        if (actor.role() != Role.HQ && actor.role() != Role.MANAGER) {
            throw forbidden("只有总部和店长可以查看异常跟进");
        }
        if (page < 1 || status == IssueStatus.CLOSED) {
            throw badRequest("请选择有效页码和未结异常状态");
        }
        String ownStore = actor.role() == Role.MANAGER ? actor.storeId() : null;
        String selectedStore = storeId == null ? ownStore : identity.requireStore(actor, storeId).id();

        // 同一次查询共用计时时刻与数据快照，门店汇总不受列表筛选与分页影响。
        var at = IssueDeadline.timestamp(clock);
        var stores = mapper.stores(actor.organizationId(), ownStore, at).stream().map(s ->
            new StoreBacklog(s.storeId(), s.storeName(), s.storeZoneId(), s.openCount(), s.overdueCount(),
                s.awaitingAcceptance(), s.inProgress(), s.awaitingReview(),
                IssueDeadline.overdueMinutes(s.earliestDueAt(), at))).toList();
        var result = mapper.openIssues(new Page<>(page, PAGE_SIZE), actor.organizationId(), selectedStore,
            status, overdueOnly, at);
        var issues = result.getRecords().stream().map(i ->
            new OpenIssue(i.id(), i.code(), i.source(), i.title(), i.storeId(), i.storeName(), i.storeZoneId(), i.businessDate(),
                i.status(), i.severity(), new Actor(i.assigneeId(), i.assigneeName()), i.dueAt(), IssueDeadline.isOverdue(i.dueAt(), at),
                IssueDeadline.overdueMinutes(i.dueAt(), at))).toList();
        return new Board(at, stores, issues, result.getTotal(), result.getCurrent(), PAGE_SIZE);
    }
}
