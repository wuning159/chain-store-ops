package cn.chainstore.ops.reports;

import static org.assertj.core.api.Assertions.assertThat;

import cn.chainstore.ops.reports.WeeklyReportApi.Stats;
import cn.chainstore.ops.reports.WeeklyReportApi.WeeklyReport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class WeeklyReportExportTest {
    @Test
    void roundsHalfPercentUpWithoutBinaryFloatingPointError() throws IOException {
        LocalDate monday = LocalDate.parse("2026-06-08");
        WeeklyReport report = new WeeklyReport(monday, monday.plusDays(6), OffsetDateTime.parse("2026-06-12T10:07:01Z"),
            List.of(), new Stats(29, 0, 171, 0, 0, 0, 0, 0), List.of(), List.of(), List.of());
        String csv = new String(WeeklyReportExport.write(report, WeeklyReportExport.Format.CSV), StandardCharsets.UTF_8);
        assertThat(csv).contains("\"15%\"");
    }
}
