package cn.chainstore.ops.closing;

import static cn.chainstore.ops.common.ApiException.badRequest;
import static cn.chainstore.ops.common.ApiException.forbidden;
import static cn.chainstore.ops.common.ApiException.notFound;

import cn.chainstore.ops.closing.ClosingApi.IssueDetail;
import cn.chainstore.ops.closing.ClosingApi.StoreChoice;
import cn.chainstore.ops.closing.IssueArchiveApi.Archive;
import cn.chainstore.ops.closing.IssueArchiveApi.Entry;
import cn.chainstore.ops.closing.IssueArchiveApi.Report;
import cn.chainstore.ops.closing.IssueArchiveApi.Search;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class IssueArchiveService {
    private static final int PAGE_SIZE = 30;
    private static final int MAX_KEYWORD_LENGTH = 80;
    private static final int MAX_DATE_YEAR = 9999;
    private final IssueArchiveMapper mapper;
    private final ClosingService closing;
    private final IdentityService identity;
    private final Clock clock;

    IssueArchiveService(IssueArchiveMapper mapper, ClosingService closing, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.closing = closing;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Archive archive(Account actor, Search search) {
        requireArchiveAccess(actor);
        validateDate(search.from());
        validateDate(search.through());
        if (search.from() != null && search.through() != null && search.from().isAfter(search.through())) {
            throw badRequest("开始营业日不能晚于结束营业日");
        }
        if (search.q() != null && search.q().length() > MAX_KEYWORD_LENGTH) {
            throw badRequest("搜索关键词最多 80 个字符");
        }
        String storeId = search.storeId() == null ? actor.storeId() : identity.requireStore(actor, search.storeId()).id();
        List<StoreChoice> stores = identity.visibleStores(actor).stream()
            .map(store -> new StoreChoice(store.id(), store.name())).toList();
        IPage<Entry> page = mapper.archive(new Page<>(search.page(), PAGE_SIZE), actor.organizationId(), storeId, search);
        return new Archive(stores, page.getRecords(), page.getTotal(), page.getCurrent(), PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(Account actor, List<String> ids) {
        requireArchiveAccess(actor);
        if (new HashSet<>(ids).size() != ids.size()) {
            throw badRequest("整改报告不能重复选择同一张异常单");
        }
        OffsetDateTime asOf = IssueDeadline.timestamp(clock);
        // 先核对全批可见性，部分不可见和不存在共用结果，避免用报告判断其他门店的单号。
        if (mapper.countVisibleIssues(actor.organizationId(), actor.storeId(), ids) != ids.size()) {
            throw notFound("批次中有异常单不存在或不可见");
        }
        List<IssueDetail> issues = ids.stream().map(id -> closing.issue(actor, id)).toList();
        return new Report(asOf, issues);
    }

    private static void requireArchiveAccess(Account actor) {
        if (actor.role() != Role.HQ && actor.role() != Role.MANAGER) {
            throw forbidden("只有总部和店长可查看异常档案和整改报告");
        }
    }

    private static void validateDate(LocalDate date) {
        if (date != null && (date.getYear() < 1 || date.getYear() > MAX_DATE_YEAR)) {
            throw badRequest("营业日年份超出有效范围");
        }
    }
}
