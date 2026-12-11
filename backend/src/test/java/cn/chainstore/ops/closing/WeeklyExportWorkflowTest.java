package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class WeeklyExportWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "export_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String EXPORT = "/api/reports/weekly/export?weekStart=2026-06-11";
    private static final String AS_OF = "2026-06-12T10:07:01Z";
    private static final String NORTH_NAME = " \u00A0=SUM(1,2),\"北街店\"\n二楼";
    private static final String REPEAT_TITLE = "＠冷柜, \"复核\"\n检查";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('export-org', '周报独立组织');
            INSERT INTO stores VALUES ('export-a', 'export-org', '北街店', 'Asia/Shanghai', '06:00'),
                                      ('export-b', 'export-org', '南街店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts VALUES ('export-a-shift', 'export-a', '营业班', '08:00', '23:00'),
                                            ('export-b-shift', 'export-b', '营业班', '08:00', '23:00');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT x.username, 'export-org', x.store_id, x.username, x.username, a.role, a.password_hash
            FROM accounts a JOIN (VALUES ('hq', 'export-hq', NULL), ('manager', 'export-manager', 'export-a'),
                ('night', 'export-staff', 'export-a')) AS x(id, username, store_id) ON a.id = x.id;
            INSERT INTO closing_plans (id, store_id, shift_id, title, template_version, starts_on, ends_before)
            VALUES ('export-a-plan', 'export-a', 'export-a-shift', '周报检查', 1, '2026-06-08', '2026-06-13'),
                   ('export-b-plan', 'export-b', 'export-b-shift', '周报检查', 1, '2026-06-12', '2026-06-13');
            INSERT INTO inspection_exemptions VALUES ('export-a', '2026-06-09', 'CLOSED');
            INSERT INTO inspections (id, plan_id, store_id, shift_id, business_date, title, shift_name,
                template_version, due_at, submitted_by, submitted_at)
            VALUES ('export-on-time', 'export-a-plan', 'export-a', 'export-a-shift', '2026-06-08', '周报检查', '营业班',
                    1, '2026-06-08T09:00Z', 'export-staff', '2026-06-08T09:00Z'),
                   ('export-late', 'export-a-plan', 'export-a', 'export-a-shift', '2026-06-10', '周报检查', '营业班',
                    1, '2026-06-10T08:00Z', 'export-staff', '2026-06-10T09:00Z'),
                   ('export-missed', 'export-a-plan', 'export-a', 'export-a-shift', '2026-06-11', '周报检查', '营业班',
                    1, '2026-06-11T08:00Z', NULL, NULL),
                   ('export-pending-a', 'export-a-plan', 'export-a', 'export-a-shift', '2026-06-12', '周报检查', '营业班',
                    1, '2026-06-12T15:00Z', NULL, NULL),
                   ('export-pending-b', 'export-b-plan', 'export-b', 'export-b-shift', '2026-06-12', '周报检查', '营业班',
                    1, '2026-06-12T15:00Z', NULL, NULL);
            INSERT INTO inspection_items (id, inspection_id, store_id, position, title, area, creates_issue,
                requires_photo_on_failure, result)
            VALUES ('export-on-time-item', 'export-on-time', 'export-a', 1, '同一问题', '前厅', true, false, 'FAIL'),
                   ('export-late-item', 'export-late', 'export-a', 1, '同一问题', '前厅', true, false, 'FAIL');
            INSERT INTO issue_reports (id, store_id, reported_by, request_id, business_date, reported_at, title, area, note,
                initial_account_id, initial_shift_id)
            VALUES ('export-report', 'export-a', 'export-staff', '00000000-0000-4000-8000-000000000008', '2026-06-09',
                    '2026-06-09T08:00Z', '停业日随手报', '前厅', '局部渗水', 'export-staff', 'export-a-shift');
            INSERT INTO issues (id, code, item_id, report_id, store_id, status, assignee_id, assignee_shift_id, due_at)
            VALUES ('export-on-time-issue', 'EXPORT-1', 'export-on-time-item', NULL, 'export-a', 'IN_PROGRESS',
                    'export-staff', 'export-a-shift', '2026-06-09T09:00Z'),
                   ('export-late-issue', 'EXPORT-2', 'export-late-item', NULL, 'export-a', 'CLOSED',
                    'export-staff', 'export-a-shift', '2026-06-11T09:00Z'),
                   ('export-ad-hoc', 'EXPORT-3', NULL, 'export-report', 'export-a', 'IN_PROGRESS',
                    'export-staff', 'export-a-shift', '2026-06-10T08:00Z');
            """);
        jdbc.update("UPDATE stores SET name = ? WHERE id = 'export-a'", NORTH_NAME);
        jdbc.update("UPDATE inspection_items SET title = ? WHERE id IN ('export-on-time-item', 'export-late-item')", REPEAT_TITLE);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void exportsSameSnapshotAsFourCsvGroupsAndTypedExcelSheets() throws Exception {
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        clock.at.set(Instant.parse(AS_OF));
        Client hq = login("export-hq");
        MockHttpServletResponse csv = download(hq, "csv", "");
        assertThat(csv.getContentType()).isEqualTo("text/csv;charset=UTF-8");
        assertThat(new String(csv.getContentAsByteArray(), StandardCharsets.UTF_8))
            .startsWith("\uFEFF\"记录类型\",\"周起始日\",\"周结束日\",\"统计时间\"")
            .contains("\r\n\"总计\",\"2026-06-08\",\"2026-06-14\",\"" + AS_OF + "\",\"\",\"\",\"\","
                + "\"1\",\"1\",\"1\",\"2\",\"2\",\"1\",\"1\",\"1\",\"67%\"")
            .contains("\r\n\"按店\"", "\r\n\"逐日\"", "\r\n\"重复问题\"")
            .contains("\"export-a\",\"' \u00A0=SUM(1,2),\"\"北街店\"\"\n二楼\"",
                "\"'＠冷柜, \"\"复核\"\"\n检查\",\"前厅\",\"2\",\"1\",\"1\",\"export-late-issue\"")
            .doesNotContain("\"export-a\",\" \u00A0=");

        MockHttpServletResponse xlsx = download(hq, "xlsx", "");
        assertThat(xlsx.getContentType()).isEqualTo(XLSX);
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(xlsx.getContentAsByteArray()))) {
            assertThat(IntStream.range(0, book.getNumberOfSheets()).mapToObj(book::getSheetName))
                .containsExactly("总计", "按店", "逐日", "重复问题");
            for (Sheet sheet : book) {
                assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("2026-06-08");
                assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("2026-06-14");
                assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEqualTo(AS_OF);
                assertThat(book.getFontAt(sheet.getRow(2).getCell(0).getCellStyle().getFontIndex()).getBold()).isTrue();
            }
            Sheet summary = book.getSheet("总计");
            assertThat(IntStream.range(0, 8).mapToObj(index -> summary.getRow(3).getCell(index).getNumericCellValue()))
                .containsExactly(1.0, 1.0, 1.0, 2.0, 2.0, 1.0, 1.0, 1.0);
            Cell rate = value(summary, 3, "完成率");
            assertThat(rate.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(rate.getNumericCellValue()).isEqualTo(2.0 / 3);
            assertThat(rate.getCellStyle().getDataFormatString()).isEqualTo("0%");
            Sheet byStore = book.getSheet("按店");
            assertThat(value(byStore, 3, "门店").getCellType()).isEqualTo(CellType.STRING);
            assertThat(value(byStore, 3, "门店").getStringCellValue()).isEqualTo(NORTH_NAME);
            assertThat(value(byStore, 4, "门店编号").getStringCellValue()).isEqualTo("export-b");
            assertThat(value(byStore, 4, "完成率").getCellType()).isEqualTo(CellType.BLANK);

            Sheet days = book.getSheet("逐日");
            assertThat(days.getLastRowNum()).isEqualTo(9);
            assertThat(value(days, 4, "营业日").getStringCellValue()).isEqualTo("2026-06-09");
            assertThat(value(days, 4, "随手报").getNumericCellValue()).isEqualTo(1);
            assertThat(value(days, 4, "完成率").getCellType()).isEqualTo(CellType.BLANK);
            Sheet recurring = book.getSheet("重复问题");
            assertThat(value(recurring, 3, "检查项").getCellType()).isEqualTo(CellType.STRING);
            assertThat(value(recurring, 3, "检查项").getStringCellValue()).isEqualTo(REPEAT_TITLE);
            assertThat(value(recurring, 3, "检查项").getCellStyle().getWrapText()).isTrue();
            assertThat(value(recurring, 3, "出现次数").getNumericCellValue()).isEqualTo(2);
            assertThat(value(recurring, 3, "最近异常ID").getStringCellValue()).isEqualTo("export-late-issue");
        }
    }

    @Test
    void appliesStoreAndRoleFiltersAndKeepsTheNoDenominatorBlank() throws Exception {
        clock.at.set(Instant.parse(AS_OF));
        Client hq = login("export-hq");
        Client manager = login("export-manager");
        Client staff = login("export-staff");
        try (XSSFWorkbook selected = new XSSFWorkbook(new ByteArrayInputStream(
                download(hq, "xlsx", "&storeId=export-b").getContentAsByteArray()))) {
            Sheet byStore = selected.getSheet("按店");
            assertThat(byStore.getLastRowNum()).isEqualTo(3);
            assertThat(value(byStore, 3, "门店编号").getStringCellValue()).isEqualTo("export-b");
            assertThat(value(selected.getSheet("总计"), 3, "完成率").getCellType()).isEqualTo(CellType.BLANK);
            assertThat(value(selected.getSheet("总计"), 3, "未到期").getNumericCellValue()).isEqualTo(1);
            assertThat(selected.getSheet("重复问题").getLastRowNum()).isEqualTo(2);
        }
        assertThat(new String(download(manager, "csv", "").getContentAsByteArray(), StandardCharsets.UTF_8))
            .contains("export-a").doesNotContain("export-b");
        mvc.perform(get(EXPORT + "&format=csv&storeId=export-b").session(manager.session())).andExpect(status().isNotFound());
        mvc.perform(get(EXPORT + "&format=xlsx&storeId=north-street").session(hq.session())).andExpect(status().isNotFound());
        mvc.perform(get(EXPORT + "&format=csv").session(staff.session())).andExpect(status().isForbidden());
        mvc.perform(get(EXPORT + "&format=csv")).andExpect(status().isUnauthorized());
        mvc.perform(get(EXPORT + "&format=pdf").session(hq.session())).andExpect(status().isBadRequest());
        mvc.perform(get(EXPORT).session(hq.session())).andExpect(status().isBadRequest());
    }

    private MockHttpServletResponse download(Client client, String format, String filters) throws Exception {
        return mvc.perform(get(EXPORT + "&format=" + format + filters).session(client.session()))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"weekly-report-2026-06-08." + format + "\""))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn().getResponse();
    }

    private static Cell value(Sheet sheet, int index, String column) {
        Row header = sheet.getRow(2);
        for (Cell cell : header) {
            if (cell.getStringCellValue().equals(column)) return sheet.getRow(index).getCell(cell.getColumnIndex());
        }
        throw new AssertionError("找不到列 " + column);
    }
}
