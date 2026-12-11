package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.InputType.NUMERIC;
import static cn.chainstore.ops.closing.ClosingApi.IssueSeverity.NORMAL;
import static cn.chainstore.ops.closing.ClosingApi.Result.*;
import static cn.chainstore.ops.common.ApiException.badRequest;

import cn.chainstore.ops.closing.ClosingApi.InspectionItem;
import cn.chainstore.ops.closing.ClosingApi.ItemSubmission;
import cn.chainstore.ops.closing.ClosingApi.Result;
import cn.chainstore.ops.closing.PlanningApi.TemplateItem;
import java.math.BigDecimal;
import org.springframework.util.StringUtils;

final class InspectionItemRules {
    static final String DECIMAL_PATTERN = "^-?[0-9]{1,9}(?:\\.[0-9]{1,3})?$";

    private InspectionItemRules() {}

    static TemplateItem templateItem(TemplateItem item) {
        String unit = item.unit() == null ? null : item.unit().strip();
        if (item.inputType() == NUMERIC) {
            if (!item.createsIssue() || !StringUtils.hasText(unit)
                    || (item.minValue() == null && item.maxValue() == null)) {
                throw badRequest("数值检查项须填写单位和至少一个阈值，并开启异常建单");
            }
            if (item.minValue() != null && item.maxValue() != null
                    && new BigDecimal(item.minValue()).compareTo(new BigDecimal(item.maxValue())) > 0) {
                throw badRequest("读数下限不能大于上限");
            }
        } else if (unit != null || item.minValue() != null || item.maxValue() != null) {
            throw badRequest("只有数值检查项可以设置单位和阈值");
        }
        if (!item.createsIssue() && (item.severity() != NORMAL || item.issueSlaHours() != null)) {
            throw badRequest("开启异常建单后才能设置异常等级和处理时限");
        }
        return new TemplateItem(item.title().strip(), item.area().strip(), item.createsIssue(),
            item.requiresPhotoOnFailure(), item.inputType(), unit, item.minValue(), item.maxValue(),
            item.allowNotApplicable(), item.severity(), item.issueSlaHours());
    }

    static ItemSubmission evaluate(InspectionItem item, ItemSubmission submitted) {
        if (submitted.result() == NOT_APPLICABLE) {
            if (!item.allowNotApplicable() || !StringUtils.hasText(submitted.note())
                    || submitted.reading() != null || submitted.attachmentId() != null) {
                throw badRequest("检查项「" + item.title() + "」填写不适用须经模板允许，并只提交原因");
            }
            return new ItemSubmission(item.id(), NOT_APPLICABLE, submitted.note().strip(), null, null);
        }

        Result result = submitted.result();
        if (item.inputType() == NUMERIC) {
            if (submitted.reading() == null || result != null) {
                throw badRequest("检查项「" + item.title() + "」须填写读数，由系统判定结果");
            }
            // 按已派任务的阈值作十进制比较，边界值合格。
            BigDecimal reading = new BigDecimal(submitted.reading());
            boolean below = item.minValue() != null && reading.compareTo(new BigDecimal(item.minValue())) < 0;
            boolean above = item.maxValue() != null && reading.compareTo(new BigDecimal(item.maxValue())) > 0;
            result = below || above ? FAIL : PASS;
        } else if (result == null || submitted.reading() != null) {
            throw badRequest("请为检查项「" + item.title() + "」选择正常或异常");
        }
        if (result == FAIL) {
            if (!StringUtils.hasText(submitted.note())) {
                throw badRequest("请填写异常检查项「" + item.title() + "」的说明");
            }
            if (item.requiresPhotoOnFailure() && !StringUtils.hasText(submitted.attachmentId())) {
                throw badRequest("异常检查项「" + item.title() + "」需要现场照片");
            }
        }
        return new ItemSubmission(item.id(), result, submitted.note(), submitted.attachmentId(), submitted.reading());
    }
}
