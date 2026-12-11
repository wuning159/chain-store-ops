package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;

import cn.chainstore.ops.closing.PlanningApi.Frequency;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ClosingMapper {
    record Plan(String storeId, String shiftId, LocalDate nextDate, LocalDate endsBefore, InspectionType inspectionType,
                Frequency frequency, int weekdayMask, Integer monthDay) {}
    record PlanTarget(String id, String organizationId) {}
    record PlanRound(int roundNumber, String name, LocalTime startsAt, LocalTime endsAt) {}
    record Check(String id, String storeId, String storeName, String storeZoneId, String shiftId, String shiftName,
                 String title, LocalDate businessDate, InspectionType inspectionType, int roundNumber, String roundName,
                 OffsetDateTime availableAt, OffsetDateTime dueAt, OffsetDateTime submittedAt,
                 String spotSupervisorId, String spotAssigneeId) {}
    record Issue(String id, String code, IssueSource source, String itemId, String inspectionId, String title, String area,
                 String storeId, String storeName, String storeZoneId, LocalDate businessDate, IssueStatus status,
                 OffsetDateTime dueAt, String assigneeId, String assigneeName, String assigneeShiftId,
                 String foundNote, String foundAttachmentId, String foundById,
                 String foundByName, OffsetDateTime foundAt, String pendingShiftId, String latestAttemptId,
                 int latestSequence, Decision latestDecision, IssueSeverity severity, String reading, String unit,
                 String minValue, String maxValue) {}
    record HandoverRow(String id, String targetShiftId, String targetShiftName, String done, String next,
                       String requestedById, String requestedByName, OffsetDateTime requestedAt, String acceptedById,
                       String acceptedByName, OffsetDateTime acceptedAt, OffsetDateTime cancelledAt) {}
    record AttemptRow(String id, int sequence, String note, String attachmentId, String submittedById,
                      String submittedByName, OffsetDateTime submittedAt, Decision decision, String reason,
                      String reviewedById, String reviewedByName, OffsetDateTime reviewedAt) {}
    record EventRow(EventType type, String actorId, String actorName, OffsetDateTime occurredAt, String note) {}
    record ReportReplay(String issueId, boolean sameContent) {}
    record SpotReplay(String inspectionId, boolean sameContent) {}

    List<PlanTarget> planTargets();
    String planOrganization(@Param("id") String id);
    Plan lockPlan(@Param("id") String id);
    List<PlanRound> planRounds(@Param("planId") String planId);
    List<LocalDate> exemptionDates(@Param("storeId") String storeId, @Param("from") LocalDate from,
                                   @Param("through") LocalDate through);
    void markGeneratedThrough(@Param("planId") String planId, @Param("date") LocalDate date);
    int insertDemoPlan(@Param("id") String id, @Param("storeId") String storeId,
                       @Param("shiftId") String shiftId, @Param("startsOn") LocalDate startsOn);
    int insertDemoItems(@Param("planId") String planId);
    int generateInspection(@Param("id") String id, @Param("planId") String planId,
                           @Param("businessDate") LocalDate businessDate, @Param("roundNumber") int roundNumber,
                           @Param("roundName") String roundName, @Param("availableAt") OffsetDateTime availableAt,
                           @Param("dueAt") OffsetDateTime dueAt);

    List<Check> inspections(@Param("storeId") String storeId, @Param("date") LocalDate date);
    SpotReplay findSpot(@Param("supervisorId") String supervisorId, @Param("request") SpotRequest request);
    int createSpot(@Param("id") String id, @Param("supervisorId") String supervisorId,
                   @Param("request") SpotRequest request, @Param("title") String title, @Param("shiftName") String shiftName,
                   @Param("businessDate") LocalDate businessDate, @Param("dueAt") OffsetDateTime dueAt);
    Check inspection(@Param("id") String id);
    String lockInspection(@Param("id") String id);
    List<InspectionItem> items(@Param("id") String id);
    int saveItem(@Param("item") ItemSubmission item);
    int submitInspection(@Param("id") String id, @Param("accountId") String accountId, @Param("at") OffsetDateTime at);

    List<Issue> issues(@Param("storeId") String storeId, @Param("date") LocalDate date,
                       @Param("includeOpenEarlier") boolean includeOpenEarlier);
    Issue issue(@Param("id") String id);
    String lockIssue(@Param("id") String id);
    String lockReporter(@Param("accountId") String accountId);
    ReportReplay findReport(@Param("storeId") String storeId, @Param("reportedBy") String reportedBy,
                            @Param("request") ReportRequest request);
    int insertReport(@Param("id") String id, @Param("storeId") String storeId, @Param("reportedBy") String reportedBy,
                     @Param("businessDate") LocalDate businessDate, @Param("at") OffsetDateTime at,
                     @Param("request") ReportRequest request);
    int createIssue(@Param("id") String id, @Param("itemId") String itemId, @Param("reportId") String reportId,
                    @Param("storeId") String storeId, @Param("accountId") String accountId, @Param("shiftId") String shiftId,
                    @Param("dueAt") OffsetDateTime dueAt, @Param("severity") IssueSeverity severity);
    int moveIssue(@Param("id") String id, @Param("expected") IssueStatus expected,
                  @Param("status") IssueStatus status, @Param("assigneeId") String assigneeId,
                  @Param("assigneeShiftId") String assigneeShiftId);
    List<ReassignmentTarget> reassignmentTargets(@Param("storeId") String storeId);

    HandoverRow latestHandover(@Param("issueId") String issueId);
    int requestHandover(@Param("id") String id, @Param("issue") Issue issue, @Param("request") HandoverRequest request,
                        @Param("accountId") String accountId, @Param("at") OffsetDateTime at);
    int acceptHandover(@Param("issueId") String issueId, @Param("id") String id,
                       @Param("accountId") String accountId, @Param("at") OffsetDateTime at);
    int cancelPendingHandover(@Param("issueId") String issueId, @Param("at") OffsetDateTime at);

    List<AttemptRow> attempts(@Param("issueId") String issueId);
    int submitAttempt(@Param("id") String id, @Param("issue") Issue issue, @Param("sequence") int sequence,
                      @Param("request") FixRequest request, @Param("accountId") String accountId,
                      @Param("at") OffsetDateTime at);
    String reviewAttempt(@Param("issueId") String issueId, @Param("id") String id, @Param("request") ReviewRequest request,
                         @Param("accountId") String accountId, @Param("at") OffsetDateTime at);

    List<EventRow> events(@Param("issueId") String issueId);
    int addEvent(@Param("issueId") String issueId, @Param("type") EventType type, @Param("accountId") String accountId,
                 @Param("at") OffsetDateTime at, @Param("note") String note);
}
