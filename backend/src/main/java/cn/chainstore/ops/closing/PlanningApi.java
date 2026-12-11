package cn.chainstore.ops.closing;

import cn.chainstore.ops.closing.ClosingApi.InputType;
import cn.chainstore.ops.closing.ClosingApi.InspectionType;
import cn.chainstore.ops.closing.ClosingApi.IssueSeverity;
import cn.chainstore.ops.closing.RoutineRounds.TimeWindow;
import cn.chainstore.ops.identity.StoreGroup;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

final class PlanningApi {
    private static final int MAX_TEXT = 100;
    private static final int MAX_ITEMS = 100;
    private static final int MAX_ID = 64;
    private static final int MAX_UNIT_LENGTH = 16;
    private static final int MAX_BATCH_SIZE = 50;
    static final int DAYS_PER_WEEK = 7;
    static final int MAX_MONTH_DAY = 31;

    private PlanningApi() {}

    record Overview(List<StoreOption> stores, List<ShiftOption> shifts, List<TemplateView> templates,
                    List<PlanView> plans, List<Exemption> exemptions, List<StoreGroup> groups) {}

    enum Frequency { DAILY, WEEKLY, MONTHLY }
    enum ExemptionKind { CLOSED, EXEMPT }

    record Exemption(String storeId, LocalDate businessDate, ExemptionKind kind) {}
    record ExemptionInput(@NotNull(message = "请选择停业或免检") ExemptionKind kind) {}

    record StoreOption(String id, String name, LocalDate businessDate) {}
    record ShiftOption(String id, String storeId, String name) {}
    record TemplateView(String id, String title, int version, List<TemplateItem> items) {}
    record PlanView(String id, String storeId, String shiftId, String templateId, String title, int version,
                    LocalDate startsOn, LocalDate revisionStartsOn, LocalDate endsBefore, InspectionType inspectionType,
                    List<TimeWindow> rounds, Frequency frequency, List<Integer> weekdays, Integer monthDay) {
        PlanView(PlanningMapper.PlanRow plan, List<TimeWindow> rounds) {
            this(plan.id(), plan.storeId(), plan.shiftId(), plan.templateId(), plan.title(), plan.version(),
                plan.startsOn(), plan.revisionStartsOn(), plan.endsBefore(), plan.inspectionType(), rounds,
                plan.frequency(), InspectionSchedule.weekdays(plan.weekdayMask()), plan.monthDay());
        }
    }

    record TemplateItem(@NotBlank(message = "请输入检查项名称") @Size(max = MAX_TEXT) String title,
                        @NotBlank(message = "请输入检查区域") @Size(max = MAX_TEXT) String area,
                        @NotNull(message = "请选择是否生成异常单") Boolean createsIssue,
                        @NotNull(message = "请选择异常时是否需要照片") Boolean requiresPhotoOnFailure,
                        InputType inputType, @Size(max = MAX_UNIT_LENGTH, message = "读数单位最多 16 个字符") String unit,
                        @Pattern(regexp = InspectionItemRules.DECIMAL_PATTERN, message = "下限须为最多 9 位整数和 3 位小数的十进制数") String minValue,
                        @Pattern(regexp = InspectionItemRules.DECIMAL_PATTERN, message = "上限须为最多 9 位整数和 3 位小数的十进制数") String maxValue,
                        Boolean allowNotApplicable, IssueSeverity severity,
                        @Digits(integer = 3, fraction = 0, message = "处理时限须填写整数小时")
                        @Min(value = IssueDeadline.MIN_SLA_HOURS, message = "处理时限最少 1 小时")
                        @Max(value = IssueDeadline.MAX_SLA_HOURS, message = "处理时限最多 720 小时") BigDecimal issueSlaHours) {
        TemplateItem {
            if (inputType == null) inputType = InputType.PASS_FAIL;
            if (allowNotApplicable == null) allowNotApplicable = false;
            if (severity == null) severity = IssueSeverity.NORMAL;
        }
    }

    record TemplateInput(@NotBlank(message = "请输入模板名称") @Size(max = MAX_TEXT) String title,
                         @NotEmpty(message = "请至少添加一条检查项") @Size(max = MAX_ITEMS)
                         List<@NotNull @Valid TemplateItem> items,
                         @Positive(message = "模板版本无效") Integer expectedVersion) {}

    record PlanInput(@NotBlank(message = "请选择模板") @Size(max = MAX_ID) String templateId,
                     @NotNull(message = "请选择模板版本") @Positive Integer templateVersion,
                     @NotBlank(message = "请选择门店") @Size(max = MAX_ID) String storeId,
                     @NotBlank(message = "请选择执行班次") @Size(max = MAX_ID) String shiftId,
                     @NotNull(message = "请选择开始营业日") LocalDate startsOn,
                     InspectionType inspectionType,
                     @Size(max = RoutineRounds.MAX_ROUNDS, message = "每天最多设置 12 轮巡检")
                     List<@NotNull @Valid TimeWindow> rounds,
                     Frequency frequency,
                     @Size(max = DAYS_PER_WEEK, message = "每周最多选择 7 天")
                     List<@NotNull @Min(1) @Max(DAYS_PER_WEEK) Integer> weekdays,
                     @Min(1) @Max(MAX_MONTH_DAY) Integer monthDay) {
        PlanInput {
            if (inspectionType == null) {
                inspectionType = InspectionType.CLOSING;
            }
            if (rounds == null) {
                rounds = List.of();
            }
            if (frequency == null) {
                frequency = Frequency.DAILY;
            }
            if (weekdays == null) {
                weekdays = List.of();
            }
        }
    }

    record VersionInput(@NotNull(message = "请选择模板版本") @Positive Integer templateVersion) {}

    record BatchPlanInput(@NotBlank(message = "请选择片区") @Size(max = MAX_ID) String groupId,
                          @NotEmpty(message = "请至少选择一家门店") @Size(max = MAX_BATCH_SIZE, message = "每批最多 50 项")
                          List<@NotNull @Valid PlanInput> plans) {}

    record VersionTarget(@NotBlank(message = "请选择计划") @Size(max = MAX_ID) String planId,
                         @NotNull @Positive Integer expectedVersion,
                         @NotNull LocalDate expectedRevisionStartsOn) {}

    record BatchVersionInput(@NotBlank(message = "请选择片区") @Size(max = MAX_ID) String groupId,
                             @NotBlank(message = "请选择模板") @Size(max = MAX_ID) String templateId,
                             @NotNull(message = "请选择模板版本") @Positive Integer templateVersion,
                             @NotEmpty(message = "请至少选择一个计划") @Size(max = MAX_BATCH_SIZE, message = "每批最多 50 项")
                             List<@NotNull @Valid VersionTarget> targets) {}

    record BatchPlanResult(List<PlanResult> plans) {}
    record PlanResult(String planId, String storeId, LocalDate effectiveOn) {}
}
