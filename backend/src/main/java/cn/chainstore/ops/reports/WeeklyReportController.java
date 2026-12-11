package cn.chainstore.ops.reports;

import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.reports.WeeklyReportApi.WeeklyReport;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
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
}
