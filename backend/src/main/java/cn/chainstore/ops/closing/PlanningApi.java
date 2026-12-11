package cn.chainstore.ops.closing;

import cn.chainstore.ops.closing.ClosingApi.InspectionType;
import cn.chainstore.ops.closing.RoutineRounds.TimeWindow;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

final class PlanningApi {
    private static final int MAX_TEXT = 100;
    private static final int MAX_ITEMS = 100;
    private static final int MAX_ID = 64;
    static final int DAYS_PER_WEEK = 7;
    static final int MAX_MONTH_DAY = 31;

    private PlanningApi() {}

    record Overview(List<StoreOption> stores, List<ShiftOption> shifts, List<TemplateView> templates,
                    List<PlanView> plans, List<Exemption> exemptions) {}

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
                        @NotNull(message = "请选择异常时是否需要照片") Boolean requiresPhotoOnFailure) {}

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
}
