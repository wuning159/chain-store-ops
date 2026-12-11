package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;

final class IssueArchiveApi {
    static final int MAX_REPORT_ISSUES = 10;
    private static final int MAX_ID_LENGTH = 64;

    private IssueArchiveApi() {}

    record Search(@Size(max = MAX_ID_LENGTH) String storeId,
                  @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                  @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                  IssueStatus status, IssueSource source, IssueSeverity severity, String q,
                  @Min(value = 1, message = "请选择有效页码") Integer page) {
        Search {
            if (page == null) page = 1;
            if (q != null) q = q.strip();
        }
    }

    record Archive(List<StoreChoice> stores, List<Entry> issues, long total, long page, int pageSize) {}

    record Entry(String id, String code, String title, String area, String storeId, String storeName, String storeZoneId,
                 LocalDate businessDate, OffsetDateTime foundAt, IssueStatus status, IssueSource source,
                 IssueSeverity severity) {}

    record ReportRequest(@NotEmpty(message = "请至少选择一张异常单")
                         @Size(max = MAX_REPORT_ISSUES, message = "一次最多生成 10 张异常的整改报告")
                         List<@NotBlank @Size(max = MAX_ID_LENGTH) String> issueIds) {}

    record Report(OffsetDateTime asOf, List<IssueDetail> issues) {}
}
