package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.PlanningApi.DAYS_PER_WEEK;
import static cn.chainstore.ops.common.ApiException.badRequest;

import cn.chainstore.ops.closing.PlanningApi.Frequency;
import cn.chainstore.ops.closing.PlanningApi.PlanInput;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

final class InspectionSchedule {
    private InspectionSchedule() {}

    static int weekdayMask(PlanInput input) {
        if ((input.frequency() == Frequency.WEEKLY) == input.weekdays().isEmpty()
                || (input.frequency() == Frequency.MONTHLY) != (input.monthDay() != null)) {
            throw badRequest("请按计划周期填写星期或每月日期");
        }
        int mask = 0;
        for (int weekday : input.weekdays()) {
            int bit = weekdayBit(weekday);
            if ((mask & bit) != 0) {
                throw badRequest("每个星期几只能选择一次");
            }
            mask |= bit;
        }
        return mask;
    }

    static List<Integer> weekdays(int mask) {
        return IntStream.rangeClosed(1, DAYS_PER_WEEK).filter(day -> (mask & weekdayBit(day)) != 0).boxed().toList();
    }

    static boolean matches(Frequency frequency, int weekdayMask, Integer monthDay, LocalDate date) {
        return switch (frequency) {
            case DAILY -> true;
            case WEEKLY -> (weekdayMask & weekdayBit(date.getDayOfWeek().getValue())) != 0;
            case MONTHLY -> date.getDayOfMonth() == monthDay;
        };
    }

    // 按 ISO 星期序号编码，最低位是周一，便于数据库约束周期配置。
    private static int weekdayBit(int weekday) {
        return 1 << (weekday - 1);
    }
}
