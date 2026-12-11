package cn.chainstore.ops.reports;

import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.reports.WeeklyReportApi.WeeklyReport;
import cn.chainstore.ops.reports.WeeklyReportExport.Format;
import java.io.IOException;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WeeklyReportController {
    private final WeeklyReportService service;

    WeeklyReportController(WeeklyReportService service) {
        this.service = service;
    }

    @GetMapping("/api/reports/weekly")
    WeeklyReport weekly(@AuthenticationPrincipal(expression = "account") Account actor,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart,
                        @RequestParam(required = false) String storeId) {
        return service.weekly(actor, weekStart, storeId);
    }

    @GetMapping("/api/reports/weekly/export")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal(expression = "account") Account actor,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart,
                                  @RequestParam(required = false) String storeId, @RequestParam String format) throws IOException {
        Format fileFormat = Format.parse(format);
        WeeklyReport report = service.weekly(actor, weekStart, storeId);
        String filename = "weekly-report-" + report.weekStart() + "." + format;
        byte[] contents = WeeklyReportExport.write(report, fileFormat);
        return ResponseEntity.ok().contentType(fileFormat.mediaType()).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
            .body(contents);
    }
}
