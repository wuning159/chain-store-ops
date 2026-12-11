package cn.chainstore.ops.reports;

import static cn.chainstore.ops.common.ApiException.badRequest;

import cn.chainstore.ops.reports.WeeklyReportApi.Stats;
import cn.chainstore.ops.reports.WeeklyReportApi.WeeklyReport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.MediaType;

final class WeeklyReportExport {
    private static final List<String> METADATA = List.of("周起始日", "周结束日", "统计时间");
    private static final List<String> STORE_COLUMNS = List.of("门店编号", "门店");
    private static final List<String> DAY_COLUMNS = List.of("营业日");
    private static final List<String> STATS_COLUMNS = List.of("按时提交", "迟交", "漏检", "未到期", "检查异常",
        "检查异常未结", "随手报", "随手报未结", "完成率");
    private static final List<String> RECURRING_COLUMNS = List.of("检查项", "区域", "出现次数", "涉及门店数", "未结数", "最近异常ID");
    private static final List<String> CSV_COLUMNS = append(append(STORE_COLUMNS, DAY_COLUMNS),
        append(STATS_COLUMNS, RECURRING_COLUMNS));
    private static final Pattern CSV_FORMULA = Pattern.compile("^[\\p{Z}\\p{Cc}\\p{Cf}]*[=+\\-@＝＋－＠]|^[\\t\\r\\n]");
    private static final int SHEET_COLUMN_WIDTH = 22;
    private static final int COLUMN_WIDTH_UNIT = 256;

    private WeeklyReportExport() {}

    enum Format {
        CSV(new MediaType("text", "csv", StandardCharsets.UTF_8)),
        XLSX(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

        private final MediaType mediaType;

        Format(MediaType mediaType) {
            this.mediaType = mediaType;
        }

        MediaType mediaType() {
            return mediaType;
        }

        static Format parse(String format) {
            return switch (format) {
                case "csv" -> CSV;
                case "xlsx" -> XLSX;
                default -> throw badRequest("导出格式须为 csv 或 xlsx");
            };
        }
    }

    static byte[] write(WeeklyReport report, Format format) throws IOException {
        List<String> metadata = List.of(report.weekStart().toString(), report.weekEnd().toString(), report.asOf().toString());
        List<Table> tables = List.of(
            new Table("总计", STATS_COLUMNS, List.of(stats(report.summary()))),
            new Table("按店", append(STORE_COLUMNS, STATS_COLUMNS), report.byStore().stream()
                .map(row -> append(List.of(row.storeId(), row.storeName()), stats(row.stats()))).toList()),
            new Table("逐日", append(DAY_COLUMNS, STATS_COLUMNS), report.daily().stream()
                .map(row -> append(List.of(row.date().toString()), stats(row.stats()))).toList()),
            new Table("重复问题", RECURRING_COLUMNS, report.recurring().stream()
                .map(row -> List.<Object>of(row.title(), row.area(), row.occurrences(), row.affectedStores(),
                    row.openCount(), row.latestIssueId())).toList()));
        return switch (format) {
            case CSV -> csv(metadata, tables);
            case XLSX -> xlsx(metadata, tables);
        };
    }

    private static List<Object> stats(Stats stats) {
        long submitted = stats.onTimeCount() + stats.lateCount();
        long counted = submitted + stats.missedCount();
        Object rate = counted == 0 ? "" : BigDecimal.valueOf(submitted).divide(BigDecimal.valueOf(counted), MathContext.DECIMAL128);
        return List.of(stats.onTimeCount(), stats.lateCount(), stats.missedCount(), stats.pendingCount(), stats.issueCount(),
            stats.openIssueCount(), stats.adHocIssueCount(), stats.openAdHocIssueCount(), rate);
    }

    private static byte[] csv(List<String> metadata, List<Table> tables) {
        StringBuilder output = new StringBuilder("\uFEFF");
        appendCsvRow(output, append(append(List.of("记录类型"), METADATA), CSV_COLUMNS));
        for (Table table : tables) {
            List<String> prefix = append(List.of(table.name()), metadata);
            List<Integer> indexes = CSV_COLUMNS.stream().map(table.columns()::indexOf).toList();
            for (List<Object> source : table.rows()) {
                List<Object> row = indexes.stream().map(index -> index < 0 ? "" : source.get(index)).toList();
                appendCsvRow(output, append(prefix, row));
            }
        }
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCsvRow(StringBuilder output, List<?> row) {
        output.append(row.stream().map(WeeklyReportExport::csvField).collect(Collectors.joining(","))).append("\r\n");
    }

    private static String csvField(Object value) {
        String text = value instanceof BigDecimal rate
            ? rate.movePointRight(2).setScale(0, RoundingMode.HALF_UP) + "%" : value.toString();
        // 引号负责 CSV 转义，单引号阻止表格软件把外部文本解释为公式。
        if (value instanceof String && CSV_FORMULA.matcher(text).find()) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static byte[] xlsx(List<String> metadata, List<Table> tables) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            CellStyle percentage = workbook.createCellStyle();
            percentage.setDataFormat(workbook.createDataFormat().getFormat("0%"));
            CellStyle heading = workbook.createCellStyle();
            Font headingFont = workbook.createFont();
            headingFont.setBold(true);
            heading.setFont(headingFont);
            CellStyle wrapped = workbook.createCellStyle();
            wrapped.setWrapText(true);
            for (Table table : tables) {
                Sheet sheet = workbook.createSheet(table.name());
                sheet.setDefaultColumnWidth(SHEET_COLUMN_WIDTH);
                sheet.setColumnWidth(METADATA.size() - 1, 36 * COLUMN_WIDTH_UNIT);
                boolean recurring = table.columns().equals(RECURRING_COLUMNS);
                if (recurring) {
                    sheet.setColumnWidth(0, 34 * COLUMN_WIDTH_UNIT);
                    sheet.setColumnWidth(1, 28 * COLUMN_WIDTH_UNIT);
                }
                int rowIndex = 0;
                Row metadataHeading = sheet.createRow(rowIndex++);
                writeSheetRow(metadataHeading, METADATA, percentage);
                metadataHeading.forEach(cell -> cell.setCellStyle(heading));
                writeSheetRow(sheet.createRow(rowIndex++), metadata, percentage);
                Row columns = sheet.createRow(rowIndex++);
                writeSheetRow(columns, table.columns(), percentage);
                columns.forEach(cell -> cell.setCellStyle(heading));
                sheet.createFreezePane(0, rowIndex);
                for (List<Object> row : table.rows()) {
                    Row sheetRow = sheet.createRow(rowIndex++);
                    writeSheetRow(sheetRow, row, percentage);
                    if (recurring) {
                        sheetRow.getCell(0).setCellStyle(wrapped);
                        sheetRow.getCell(1).setCellStyle(wrapped);
                    }
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void writeSheetRow(Row row, List<?> values, CellStyle percentage) {
        for (int index = 0; index < values.size(); index++) {
            Object value = values.get(index);
            Cell cell = row.createCell(index);
            if (value instanceof Number number) {
                cell.setCellValue(number.doubleValue());
                if (number instanceof BigDecimal) cell.setCellStyle(percentage);
            } else if (!value.equals("")) {
                cell.setCellValue(value.toString());
            }
        }
    }

    private static <T> List<T> append(List<? extends T> prefix, List<? extends T> suffix) {
        List<T> result = new ArrayList<>(prefix);
        result.addAll(suffix);
        return result;
    }

    private record Table(String name, List<String> columns, List<List<Object>> rows) {}
}
