package cn.chainstore.ops.closing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class ClosingApi {
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_NOTE_LENGTH = 2000;
    private static final int MAX_REPORT_TITLE_LENGTH = 120;
    private static final int MAX_REPORT_AREA_LENGTH = 80;

    enum Action { SUBMIT, HANDOVER, ACCEPT, SUBMIT_FIX, REVIEW, REASSIGN, FOLLOW_UP }
    enum InspectionType { OPENING, CLOSING, ROUTINE, SPOT }
    enum InspectionStatus { UPCOMING, PENDING, OVERDUE, SUBMITTED }
    enum IssueStatus { IN_PROGRESS, AWAITING_ACCEPTANCE, AWAITING_REVIEW, CLOSED }
    enum IssueSource { INSPECTION, AD_HOC }
    enum InputType { PASS_FAIL, NUMERIC }
    enum Result { PASS, FAIL, NOT_APPLICABLE }
    enum IssueSeverity { NORMAL, HIGH, CRITICAL }
    enum Decision { APPROVE, RETURN }
    enum EventType {
        CREATED, HANDOVER_REQUESTED, HANDOVER_ACCEPTED, FIX_SUBMITTED, FIX_RESUBMITTED, RETURNED, CLOSED, REASSIGNED,
        FOLLOW_UP_NOTED
    }

    record StoreChoice(String id, String name) {}
    record Actor(String id, String displayName) {}
    record ShiftChoice(String id, String name) {}
    record ReassignmentTarget(String accountId, String displayName, String shiftId, String shiftName) {}
    record ReportTargets(String storeId, List<ReassignmentTarget> targets) {}
    record ReportRequest(@NotNull(message = "缺少上报请求标识") UUID requestId,
                         @NotBlank(message = "请填写标题") @Size(max = MAX_REPORT_TITLE_LENGTH, message = "标题过长") String title,
                         @NotBlank(message = "请填写区域") @Size(max = MAX_REPORT_AREA_LENGTH, message = "区域过长") String area,
                         @NotBlank(message = "请填写现场说明") @Size(max = MAX_NOTE_LENGTH, message = "现场说明过长") String note,
                         String attachmentId, @NotBlank(message = "请选择负责人") String accountId,
                         @NotBlank(message = "请选择执行班次") String shiftId) {}

    record SpotOptions(List<ReassignmentTarget> targets) {}
    record SpotRequest(@NotNull(message = "缺少抽检请求标识") UUID requestId,
                       @NotBlank(message = "请选择抽检门店") @Size(max = MAX_ID_LENGTH) String storeId,
                       @NotBlank(message = "请选择抽检模板") @Size(max = MAX_ID_LENGTH) String templateId,
                       @NotNull(message = "请选择模板版本") @Positive Integer templateVersion,
                       @NotBlank(message = "请选择整改负责人") @Size(max = MAX_ID_LENGTH) String accountId,
                       @NotBlank(message = "请选择整改班次") @Size(max = MAX_ID_LENGTH) String shiftId) {}

    record Workspace(LocalDate businessDate, List<StoreChoice> stores, List<InspectionSummary> inspections,
                     List<IssueSummary> issues) {}

    record InspectionSummary(String id, String storeId, String storeName, String storeZoneId, LocalDate businessDate,
                             String shiftName, String title, InspectionType inspectionType, int roundNumber,
                             String roundName, OffsetDateTime availableAt, OffsetDateTime dueAt, InspectionStatus status,
                             OffsetDateTime submittedAt, List<Action> allowedActions) {}

    record InspectionDetail(String id, String storeId, String storeName, String storeZoneId, LocalDate businessDate,
                            String shiftName, String title, InspectionType inspectionType, int roundNumber,
                            String roundName, OffsetDateTime availableAt, OffsetDateTime dueAt, InspectionStatus status,
                            OffsetDateTime submittedAt, List<Action> allowedActions, List<InspectionItem> items) {
        InspectionDetail(InspectionSummary summary, List<InspectionItem> items) {
            this(summary.id(), summary.storeId(), summary.storeName(), summary.storeZoneId(), summary.businessDate(),
                summary.shiftName(), summary.title(), summary.inspectionType(), summary.roundNumber(), summary.roundName(),
                summary.availableAt(), summary.dueAt(), summary.status(), summary.submittedAt(), summary.allowedActions(),
                items);
        }
    }

    record InspectionItem(String id, String title, String area, boolean createsIssue,
                          boolean requiresPhotoOnFailure, Result result, String note, String attachmentId,
                          String issueId, InputType inputType, String unit, String minValue, String maxValue,
                          boolean allowNotApplicable, IssueSeverity severity, Integer issueSlaHours, String reading) {}

    record InspectionSubmission(@NotEmpty(message = "请填写全部检查项") List<@NotNull @Valid ItemSubmission> items) {}
    record ItemSubmission(@NotBlank(message = "缺少检查项标识") String itemId,
                          Result result, @Size(max = MAX_NOTE_LENGTH, message = "检查说明过长") String note,
                          String attachmentId, @Pattern(regexp = InspectionItemRules.DECIMAL_PATTERN,
                              message = "读数须为最多 9 位整数和 3 位小数的十进制数") String reading) {}

    record IssueSummary(String id, String code, IssueSource source, String title, String storeId, String storeName,
                        String storeZoneId, LocalDate businessDate, IssueStatus status, IssueSeverity severity,
                        Actor assignee, OffsetDateTime dueAt,
                        boolean overdue, long overdueMinutes, boolean reworkRequired, List<Action> allowedActions) {}

    record IssueDetail(String id, String code, IssueSource source, String title, String area, String storeId,
                       String storeName, String storeZoneId, LocalDate businessDate, IssueStatus status,
                       IssueSeverity severity, Actor assignee,
                       OffsetDateTime dueAt, boolean overdue,
                       long overdueMinutes, boolean reworkRequired, List<Action> allowedActions,
                       InspectionLink inspection, Found found, Handover handover, List<ShiftChoice> handoverTargets,
                       List<Attempt> attempts, List<Event> timeline, List<ReassignmentTarget> reassignmentTargets) {
        IssueDetail(IssueSummary summary, String area, InspectionLink inspection, Found found, Handover handover,
                    List<ShiftChoice> targets, List<Attempt> attempts, List<Event> timeline,
                    List<ReassignmentTarget> reassignmentTargets) {
            this(summary.id(), summary.code(), summary.source(), summary.title(), area, summary.storeId(), summary.storeName(),
                summary.storeZoneId(), summary.businessDate(), summary.status(), summary.severity(), summary.assignee(),
                summary.dueAt(), summary.overdue(),
                summary.overdueMinutes(), summary.reworkRequired(), summary.allowedActions(), inspection, found, handover,
                targets, attempts, timeline, reassignmentTargets);
        }
    }

    record InspectionLink(String id, String itemId, String itemTitle, String reading, String unit,
                          String minValue, String maxValue) {}
    record Found(String note, String attachmentId, Actor by, OffsetDateTime at) {}
    record Handover(String id, String targetShiftId, String targetShiftName, String done, String next, Actor requestedBy,
                    OffsetDateTime requestedAt, Actor acceptedBy, OffsetDateTime acceptedAt, OffsetDateTime cancelledAt) {}
    record Attempt(String id, int sequence, String note, String attachmentId, Actor submittedBy,
                   OffsetDateTime submittedAt, Review review) {}
    record Review(Decision decision, String reason, Actor reviewedBy, OffsetDateTime reviewedAt) {}
    record Event(EventType type, Actor by, OffsetDateTime at, String note) {}

    record HandoverRequest(@NotBlank(message = "请选择目标班次") String targetShiftId,
                           @NotBlank(message = "请填写已处理事项") @Size(max = MAX_NOTE_LENGTH) String done,
                           @NotBlank(message = "请填写下一步") @Size(max = MAX_NOTE_LENGTH) String next) {}
    record FixRequest(@NotBlank(message = "请填写整改说明") @Size(max = MAX_NOTE_LENGTH) String note,
                      @NotBlank(message = "请上传本轮整改照片") String attachmentId) {}
    record ReviewRequest(@NotNull(message = "请选择复核结果") Decision decision,
                         @Size(max = MAX_NOTE_LENGTH) String reason) {}
    record ReassignmentRequest(@NotBlank(message = "请选择接手店员") String accountId,
                               @NotBlank(message = "请选择接手店员的班次") String shiftId,
                               @NotBlank(message = "请填写转派原因") @Size(max = MAX_NOTE_LENGTH) String note) {}
    record FollowUpRequest(@NotBlank(message = "请填写跟进备注")
                           @Size(max = MAX_NOTE_LENGTH, message = "跟进备注过长") String note) {}
}
