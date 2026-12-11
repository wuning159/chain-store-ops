package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;
import static cn.chainstore.ops.common.ApiException.*;

import cn.chainstore.ops.attachment.AttachmentService;
import cn.chainstore.ops.closing.ClosingMapper.Check;
import cn.chainstore.ops.closing.ClosingMapper.Issue;
import cn.chainstore.ops.closing.ClosingMapper.ReportReplay;
import cn.chainstore.ops.closing.ClosingMapper.SpotReplay;
import cn.chainstore.ops.closing.PlanningMapper.TemplateHead;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import cn.chainstore.ops.identity.Shift;
import cn.chainstore.ops.identity.Store;
import cn.chainstore.ops.notification.IssueNoticePublisher;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
class ClosingService {
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");
    private final ClosingMapper mapper;
    private final PlanningMapper planning;
    private final IdentityService identity;
    private final AttachmentService attachments;
    private final IssueNoticePublisher notices;
    private final Clock clock;
    private final int issueSlaHours;

    ClosingService(ClosingMapper mapper, PlanningMapper planning, IdentityService identity,
                   AttachmentService attachments, IssueNoticePublisher notices, Clock clock,
                   @Value("${chainstore.issue.sla-hours}") int issueSlaHours) {
        if (issueSlaHours < IssueDeadline.MIN_SLA_HOURS || issueSlaHours > IssueDeadline.MAX_SLA_HOURS) {
            throw new IllegalArgumentException("异常处理时限须为 1 至 720 小时");
        }
        this.mapper = mapper;
        this.planning = planning;
        this.identity = identity;
        this.attachments = attachments;
        this.notices = notices;
        this.clock = clock;
        this.issueSlaHours = issueSlaHours;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Workspace workspace(Account actor, LocalDate date) {
        var stores = identity.visibleStores(actor);
        var now = now();
        var today = stores.isEmpty() ? now.atZoneSameInstant(DEFAULT_ZONE).toLocalDate()
            : identity.businessDate(stores.getFirst(), now.toInstant());
        var selected = date == null ? today : date;
        var inspections = new ArrayList<InspectionSummary>();
        var issues = new ArrayList<IssueSummary>();
        for (var store : stores) {
            boolean includeOpenEarlier = selected.equals(identity.businessDate(store, now.toInstant()));
            for (Check check : mapper.inspections(store.id(), selected)) {
                boolean eligible = canSubmitCheck(actor, check);
                if (actor.role() != Role.STAFF || eligible || check.submittedAt() != null) {
                    inspections.add(inspectionSummary(check, eligible, now));
                }
            }
            var storeIssues = mapper.issues(store.id(), selected, includeOpenEarlier);
            var assignees = actor.role() == Role.MANAGER && storeIssues.stream().anyMatch(ClosingService::canReassign)
                ? mapper.reassignmentTargets(store.id()) : List.<ReassignmentTarget>of();
            for (Issue issue : storeIssues) {
                boolean hasReplacement = canReassign(issue) &&
                    assignees.stream().anyMatch(target -> !target.accountId().equals(issue.assigneeId()));
                issues.add(issueSummary(actor, issue, handoverTargets(actor, issue), hasReplacement, now));
            }
        }
        return new Workspace(selected, stores.stream().map(store -> new StoreChoice(store.id(), store.name())).toList(),
            inspections, issues);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SpotOptions spotOptions(Account actor, String storeId) {
        requireSpotSupervisor(actor);
        identity.requireStore(actor, storeId);
        return new SpotOptions(mapper.reassignmentTargets(storeId));
    }

    @Transactional
    public InspectionDetail startSpot(Account actor, SpotRequest request) {
        requireSpotSupervisor(actor);
        identity.requireCurrentBusinessActor(actor);
        Store store = identity.requireStoreForEvidence(actor, request.storeId());
        // 同一督导的请求串行查重，重试沿用原始抽检快照和责任人。
        mapper.lockReporter(actor.id());
        SpotReplay prior = mapper.findSpot(actor.id(), request);
        if (prior != null) {
            if (!prior.sameContent()) {
                throw conflict("同一抽检请求已用于其他内容");
            }
            return inspectionDetail(actor, requireInspection(actor, prior.inspectionId()));
        }
        if (!eligibleAssignee(store.id(), request.accountId(), request.shiftId())) {
            throw badRequest("请选择本店有资格处理异常的店员和班次");
        }
        TemplateHead version = planning.version(actor.organizationId(), request.templateId(), request.templateVersion());
        if (version == null) {
            throw notFound("模板或指定版本不存在");
        }
        Shift shift = identity.shift(store.id(), request.shiftId());
        OffsetDateTime at = now();
        LocalDate businessDate = identity.businessDate(store, at.toInstant());
        OffsetDateTime dueAt = businessDate.plusDays(1).atTime(store.businessDayStart())
            .atZone(ZoneId.of(store.zoneId())).toOffsetDateTime();
        String id = UUID.randomUUID().toString();
        if (mapper.createSpot(id, actor.id(), request, version.title(), shift.name(), businessDate, dueAt) == 0) {
            throw conflict("该模板版本没有可以抽检的检查项");
        }
        return inspectionDetail(actor, requireInspection(actor, id));
    }

    private static void requireSpotSupervisor(Account actor) {
        if (actor.role() != Role.SUPERVISOR) {
            throw forbidden("只有区域督导可以发起专项抽检");
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InspectionDetail inspection(Account actor, String id) {
        return inspectionDetail(actor, requireInspection(actor, id));
    }

    @Transactional
    public InspectionDetail submitInspection(Account actor, String id, InspectionSubmission request) {
        identity.requireCurrentBusinessActor(actor);
        Check check = requireInspection(actor, id);
        boolean spot = check.inspectionType() == InspectionType.SPOT;
        if (!canSubmitCheck(actor, check)) {
            throw forbidden(spot ? "只有发起督导可以提交该抽检" : "只有该检查班次的店员可以提交");
        }
        mapper.lockInspection(id);
        check = requireInspection(actor, id);
        if (check.submittedAt() != null) {
            throw conflict("这份检查已提交");
        }
        if (isUpcoming(check, now())) {
            throw conflict("本轮巡检尚未开始");
        }
        if (spot && !eligibleAssignee(check.storeId(), check.spotAssigneeId(), check.shiftId())) {
            throw conflict("抽检负责人已失去该班次资格，请重新发起抽检");
        }

        List<InspectionItem> items = mapper.items(id);
        HashMap<String, ItemSubmission> submissions = new HashMap<>();
        for (ItemSubmission submitted : request.items()) {
            if (submissions.putIfAbsent(submitted.itemId(), submitted) != null) {
                throw badRequest("检查项不能重复提交");
            }
        }
        if (submissions.size() != items.size()) {
            throw badRequest("请提交该检查的全部检查项");
        }
        for (InspectionItem item : items) {
            ItemSubmission submitted = submissions.get(item.id());
            if (submitted == null) {
                throw badRequest("检查项不属于该检查");
            }
            submissions.put(item.id(), InspectionItemRules.evaluate(item, submitted));
        }

        String storeId = check.storeId();
        // 同时绑定多张照片时固定加锁顺序，避免两份检查互相等待照片锁。
        submissions.values().stream().map(ItemSubmission::attachmentId).filter(attachmentId -> attachmentId != null).sorted()
            .forEach(attachmentId -> attachments.claim(attachmentId, actor, storeId));

        OffsetDateTime at = now();
        String assigneeId = spot ? check.spotAssigneeId() : actor.id();
        requireUpdated(mapper.submitInspection(id, actor.id(), at));
        for (InspectionItem item : items) {
            ItemSubmission submitted = submissions.get(item.id());
            requireUpdated(mapper.saveItem(submitted));
            if (submitted.result() == Result.FAIL && item.createsIssue()) {
                String issueId = UUID.randomUUID().toString();
                // 建单采用已派快照的等级和时限，后续模板及人员变动不影响截止时间。
                int hours = item.issueSlaHours() == null ? issueSlaHours : item.issueSlaHours();
                mapper.createIssue(issueId, item.id(), null, storeId, assigneeId, check.shiftId(), at.plusHours(hours),
                    item.severity());
                mapper.addEvent(issueId, EventType.CREATED, actor.id(), at, submitted.note());
            }
        }
        return inspectionDetail(actor, requireInspection(actor, id));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IssueDetail issue(Account actor, String id) {
        return issueDetail(actor, requireIssue(actor, id));
    }

    @Transactional(readOnly = true)
    public ReportTargets reportTargets(Account actor) {
        requireReporter(actor);
        List<ReassignmentTarget> targets = mapper.reassignmentTargets(actor.storeId()).stream()
            .filter(target -> actor.role() == Role.MANAGER || actor.id().equals(target.accountId())).toList();
        return new ReportTargets(actor.storeId(), targets);
    }

    @Transactional
    public IssueDetail report(Account actor, ReportRequest request) {
        identity.requireCurrentBusinessActor(actor);
        requireReporter(actor);
        String storeId = actor.storeId();
        // 同一上报人的并发请求串行查重，重放原请求时无需重新占用照片或校验已变更的班次。
        mapper.lockReporter(actor.id());
        ReportReplay prior = mapper.findReport(storeId, actor.id(), request);
        if (prior != null) {
            if (!prior.sameContent()) {
                throw conflict("同一上报请求已用于其他内容");
            }
            mapper.lockIssue(prior.issueId());
            return issueDetail(actor, requireIssue(actor, prior.issueId()));
        }
        if (actor.role() == Role.STAFF && !actor.id().equals(request.accountId())) {
            throw forbidden("店员上报时只能选择本人");
        }
        if (!eligibleAssignee(storeId, request.accountId(), request.shiftId())) {
            throw badRequest("请选择本店有资格处理异常的店员和班次");
        }
        if (request.attachmentId() != null) {
            attachments.claim(request.attachmentId(), actor, storeId);
        }
        Store store = identity.requireStore(actor, storeId);
        OffsetDateTime at = now();
        String issueId = UUID.randomUUID().toString();
        mapper.insertReport(issueId, storeId, actor.id(), identity.businessDate(store, at.toInstant()), at, request);
        mapper.createIssue(issueId, null, issueId, storeId, request.accountId(), request.shiftId(), at.plusHours(issueSlaHours),
            IssueSeverity.NORMAL);
        mapper.addEvent(issueId, EventType.CREATED, actor.id(), at, request.note());
        if (actor.role() == Role.MANAGER) {
            notices.reportAssigned(issueId, storeId, request.accountId(), at);
        }
        return issueDetail(actor, requireIssue(actor, issueId));
    }

    private static void requireReporter(Account actor) {
        if (actor.role() != Role.STAFF && actor.role() != Role.MANAGER) {
            throw forbidden("只有店员和店长可以随手报");
        }
    }

    private boolean eligibleAssignee(String storeId, String accountId, String shiftId) {
        return mapper.reassignmentTargets(storeId).stream()
            .anyMatch(target -> target.accountId().equals(accountId) && target.shiftId().equals(shiftId));
    }

    @Transactional
    public IssueDetail requestHandover(Account actor, String id, HandoverRequest request) {
        Issue issue = lockIssue(actor, id);
        requireOwner(actor, issue);
        var target = handoverTargets(actor, issue).stream().filter(shift -> shift.id().equals(request.targetShiftId()))
            .findFirst().orElseThrow(() -> badRequest("请选择有其他店员可接手的班次"));
        var at = now();
        String handoverId = UUID.randomUUID().toString();
        mapper.requestHandover(handoverId, issue, request, actor.id(), at);
        move(issue, IssueStatus.AWAITING_ACCEPTANCE, issue.assigneeId(), issue.assigneeShiftId());
        String note = "交给" + target.name() + "。已处理：" + request.done() + "。下一步：" + request.next();
        mapper.addEvent(id, EventType.HANDOVER_REQUESTED, actor.id(), at, note);
        notices.handoverRequested(id, issue.storeId(), target.id(), actor.id(), handoverId, at);
        return issueDetail(actor, requireIssue(actor, id));
    }

    @Transactional
    public IssueDetail acceptHandover(Account actor, String id, String handoverId) {
        Issue issue = lockIssue(actor, id);
        if (actor.role() != Role.STAFF) {
            throw forbidden("只有目标班次的店员可以接手");
        }
        requireStatus(issue, IssueStatus.AWAITING_ACCEPTANCE);
        var pending = mapper.latestHandover(id);
        if (pending == null || pending.acceptedAt() != null || pending.cancelledAt() != null
            || !handoverId.equals(pending.id())) {
            throw conflict("交接记录已变更，请刷新后再试");
        }
        if (!canAccept(actor, issue)) {
            throw forbidden("只有目标班次的店员可以接手");
        }
        var at = now();
        requireUpdated(mapper.acceptHandover(id, handoverId, actor.id(), at));
        move(issue, IssueStatus.IN_PROGRESS, actor.id(), pending.targetShiftId());
        mapper.addEvent(id, EventType.HANDOVER_ACCEPTED, actor.id(), at, pending.targetShiftName() + "确认接手");
        return issueDetail(actor, requireIssue(actor, id));
    }

    @Transactional
    public IssueDetail reassign(Account actor, String id, ReassignmentRequest request) {
        Issue issue = lockIssue(actor, id);
        if (actor.role() != Role.MANAGER) {
            throw forbidden("只有本店店长可以转派");
        }
        if (!canReassign(issue)) {
            throw conflict("仅处理中或待接手的异常单可以转派");
        }
        var target = mapper.reassignmentTargets(issue.storeId()).stream()
            .filter(candidate -> !candidate.accountId().equals(issue.assigneeId())
                && candidate.accountId().equals(request.accountId()) && candidate.shiftId().equals(request.shiftId()))
            .findFirst().orElseThrow(() -> badRequest("请选择本店其他已启用且有班次的店员"));
        var at = now();
        if (issue.status() == IssueStatus.AWAITING_ACCEPTANCE) {
            // 保留原交接说明，已取消的交接不能再被接手。
            requireUpdated(mapper.cancelPendingHandover(id, at));
        }
        move(issue, IssueStatus.IN_PROGRESS, target.accountId(), target.shiftId());
        String note = "%s 转派给 %s（%s）。原因：%s"
            .formatted(issue.assigneeName(), target.displayName(), target.shiftName(), request.note());
        mapper.addEvent(id, EventType.REASSIGNED, actor.id(), at, note);
        notices.reassigned(id, issue.storeId(), target.accountId(), at);
        return issueDetail(actor, requireIssue(actor, id));
    }

    @Transactional
    public IssueDetail followUp(Account actor, String id, FollowUpRequest request) {
        Issue issue = lockIssue(actor, id);
        if (actor.role() != Role.MANAGER) {
            throw forbidden("只有本店店长可以记录跟进备注");
        }
        if (issue.status() == IssueStatus.CLOSED) {
            throw conflict("已关闭的异常单不能添加跟进备注");
        }
        requireUpdated(mapper.addEvent(id, EventType.FOLLOW_UP_NOTED, actor.id(), now(), request.note().strip()));
        return issueDetail(actor, issue);
    }

    @Transactional
    public IssueDetail submitFix(Account actor, String id, FixRequest request) {
        Issue issue = lockIssue(actor, id);
        requireOwner(actor, issue);
        attachments.claim(request.attachmentId(), actor, issue.storeId());
        var at = now();
        String attemptId = UUID.randomUUID().toString();
        mapper.submitAttempt(attemptId, issue, issue.latestSequence() + 1, request, actor.id(), at);
        move(issue, IssueStatus.AWAITING_REVIEW, issue.assigneeId(), issue.assigneeShiftId());
        var event = issue.latestDecision() == Decision.RETURN ? EventType.FIX_RESUBMITTED : EventType.FIX_SUBMITTED;
        mapper.addEvent(id, event, actor.id(), at, request.note());
        notices.reviewRequested(id, issue.storeId(), attemptId, at);
        return issueDetail(actor, requireIssue(actor, id));
    }

    @Transactional
    public IssueDetail review(Account actor, String id, String attemptId, ReviewRequest request) {
        Issue issue = lockIssue(actor, id);
        if (actor.role() != Role.MANAGER) {
            throw forbidden("只有本店店长可以复核");
        }
        requireStatus(issue, IssueStatus.AWAITING_REVIEW);
        if (!attemptId.equals(issue.latestAttemptId())) {
            throw conflict("整改轮次已变更，请刷新后再试");
        }
        boolean returned = request.decision() == Decision.RETURN;
        if (returned && !StringUtils.hasText(request.reason())) {
            throw badRequest("退回时请填写补改原因");
        }
        var at = now();
        String submitter = mapper.reviewAttempt(id, attemptId, request, actor.id(), at);
        if (submitter == null) {
            throw conflict("本轮整改已复核");
        }
        move(issue, returned ? IssueStatus.IN_PROGRESS : IssueStatus.CLOSED, submitter, issue.assigneeShiftId());
        mapper.addEvent(id, returned ? EventType.RETURNED : EventType.CLOSED, actor.id(), at, request.reason());
        notices.reviewed(id, issue.storeId(), submitter, attemptId, returned, at);
        return issueDetail(actor, requireIssue(actor, id));
    }

    private Check requireInspection(Account actor, String id) {
        Check check = mapper.inspection(id);
        if (check == null) {
            throw notFound("检查不存在");
        }
        identity.requireStore(actor, check.storeId());
        return check;
    }

    private InspectionDetail inspectionDetail(Account actor, Check check) {
        return new InspectionDetail(inspectionSummary(check, canSubmitCheck(actor, check), now()), mapper.items(check.id()));
    }

    private boolean canSubmitCheck(Account actor, Check check) {
        if (check.inspectionType() == InspectionType.SPOT) {
            return actor.role() == Role.SUPERVISOR && actor.id().equals(check.spotSupervisorId());
        }
        return identity.isAssignedToShift(actor, check.storeId(), check.shiftId());
    }

    private InspectionSummary inspectionSummary(Check check, boolean eligible, OffsetDateTime at) {
        InspectionStatus status = InspectionStatus.PENDING;
        if (check.submittedAt() != null) {
            status = InspectionStatus.SUBMITTED;
        } else if (isUpcoming(check, at)) {
            status = InspectionStatus.UPCOMING;
        } else if (at.isAfter(check.dueAt())) {
            status = InspectionStatus.OVERDUE;
        }
        var actions = eligible && (status == InspectionStatus.PENDING || status == InspectionStatus.OVERDUE)
            ? List.of(Action.SUBMIT) : List.<Action>of();
        return new InspectionSummary(check.id(), check.storeId(), check.storeName(), check.storeZoneId(),
            check.businessDate(), check.shiftName(), check.title(), check.inspectionType(), check.roundNumber(),
            check.roundName(), check.availableAt(), check.dueAt(), status, check.submittedAt(), actions);
    }

    private static boolean isUpcoming(Check check, OffsetDateTime at) {
        return check.availableAt() != null && at.isBefore(check.availableAt());
    }

    private Issue requireIssue(Account actor, String id) {
        Issue issue = mapper.issue(id);
        if (issue == null) {
            throw notFound("异常单不存在");
        }
        identity.requireStore(actor, issue.storeId());
        return issue;
    }

    private Issue lockIssue(Account actor, String id) {
        identity.requireCurrentBusinessActor(actor);
        requireIssue(actor, id);
        // 先取得原单行锁，再重新读取交接、整改和状态，防止并发操作沿用锁前快照。
        mapper.lockIssue(id);
        return requireIssue(actor, id);
    }

    private static void requireOwner(Account actor, Issue issue) {
        if (!isOwner(actor, issue)) {
            throw forbidden("只有当前负责人可以操作该异常单");
        }
        requireStatus(issue, IssueStatus.IN_PROGRESS);
    }

    private static boolean isOwner(Account actor, Issue issue) {
        return actor.role() == Role.STAFF && actor.id().equals(issue.assigneeId());
    }

    private boolean canAccept(Account actor, Issue issue) {
        return !isOwner(actor, issue) && issue.pendingShiftId() != null
            && identity.isAssignedToShift(actor, issue.storeId(), issue.pendingShiftId());
    }

    private static boolean canReassign(Issue issue) {
        return issue.status() == IssueStatus.IN_PROGRESS || issue.status() == IssueStatus.AWAITING_ACCEPTANCE;
    }

    private List<Shift> handoverTargets(Account actor, Issue issue) {
        return isOwner(actor, issue) && issue.status() == IssueStatus.IN_PROGRESS
            ? identity.handoverShifts(issue.storeId(), issue.assigneeShiftId(), issue.assigneeId()) : List.of();
    }

    private static void requireStatus(Issue issue, IssueStatus expected) {
        if (issue.status() != expected) {
            throw conflict("异常单状态已变更，请刷新后再试");
        }
    }

    private void move(Issue issue, IssueStatus status, String assigneeId, String shiftId) {
        requireUpdated(mapper.moveIssue(issue.id(), issue.status(), status, assigneeId, shiftId));
    }

    private static void requireUpdated(int changed) {
        if (changed != 1) {
            throw conflict("记录已变更，请刷新后再试");
        }
    }

    private IssueSummary issueSummary(Account actor, Issue issue, List<Shift> targets, boolean hasReplacement,
                                      OffsetDateTime at) {
        var actions = new ArrayList<Action>();
        switch (issue.status()) {
            case IN_PROGRESS -> {
                if (isOwner(actor, issue)) {
                    if (!targets.isEmpty()) {
                        actions.add(Action.HANDOVER);
                    }
                    actions.add(Action.SUBMIT_FIX);
                }
            }
            case AWAITING_ACCEPTANCE -> {
                if (canAccept(actor, issue)) {
                    actions.add(Action.ACCEPT);
                }
            }
            case AWAITING_REVIEW -> {
                if (actor.role() == Role.MANAGER) {
                    actions.add(Action.REVIEW);
                }
            }
            case CLOSED -> { }
        }
        if (hasReplacement) {
            actions.add(Action.REASSIGN);
        }
        boolean open = issue.status() != IssueStatus.CLOSED;
        if (open && actor.role() == Role.MANAGER) {
            actions.add(Action.FOLLOW_UP);
        }
        boolean overdue = open && IssueDeadline.isOverdue(issue.dueAt(), at);
        long overdueMinutes = overdue ? IssueDeadline.overdueMinutes(issue.dueAt(), at) : 0;
        return new IssueSummary(issue.id(), issue.code(), issue.source(), issue.title(), issue.storeId(), issue.storeName(),
            issue.storeZoneId(), issue.businessDate(), issue.status(), issue.severity(), new Actor(issue.assigneeId(), issue.assigneeName()),
            issue.dueAt(), overdue, overdueMinutes, issue.latestDecision() == Decision.RETURN, actions);
    }

    private IssueDetail issueDetail(Account actor, Issue issue) {
        var shifts = handoverTargets(actor, issue);
        var assignees = actor.role() == Role.MANAGER && canReassign(issue)
            ? mapper.reassignmentTargets(issue.storeId()).stream()
                .filter(target -> !target.accountId().equals(issue.assigneeId())).toList()
            : List.<ReassignmentTarget>of();
        var summary = issueSummary(actor, issue, shifts, !assignees.isEmpty(), now());
        InspectionLink link = issue.source() == IssueSource.INSPECTION
            ? new InspectionLink(issue.inspectionId(), issue.itemId(), issue.title(), issue.reading(), issue.unit(),
                issue.minValue(), issue.maxValue()) : null;
        var found = new Found(issue.foundNote(), issue.foundAttachmentId(),
            new Actor(issue.foundById(), issue.foundByName()), issue.foundAt());
        var latest = mapper.latestHandover(issue.id());
        Handover handover = latest == null ? null : new Handover(latest.id(), latest.targetShiftId(), latest.targetShiftName(),
            latest.done(), latest.next(), new Actor(latest.requestedById(), latest.requestedByName()), latest.requestedAt(),
            latest.acceptedById() == null ? null : new Actor(latest.acceptedById(), latest.acceptedByName()),
            latest.acceptedAt(), latest.cancelledAt());
        var targets = shifts.stream().map(shift -> new ShiftChoice(shift.id(), shift.name())).toList();
        var attempts = mapper.attempts(issue.id()).stream().map(row -> {
            Review review = row.decision() == null ? null : new Review(row.decision(), row.reason(),
                new Actor(row.reviewedById(), row.reviewedByName()), row.reviewedAt());
            return new Attempt(row.id(), row.sequence(), row.note(), row.attachmentId(),
                new Actor(row.submittedById(), row.submittedByName()), row.submittedAt(), review);
        }).toList();
        var timeline = mapper.events(issue.id()).stream().map(row -> new Event(row.type(),
            new Actor(row.actorId(), row.actorName()), row.occurredAt(), row.note())).toList();
        return new IssueDetail(summary, issue.area(), link, found, handover, targets, attempts, timeline, assignees);
    }

    private OffsetDateTime now() {
        return IssueDeadline.timestamp(clock);
    }
}
