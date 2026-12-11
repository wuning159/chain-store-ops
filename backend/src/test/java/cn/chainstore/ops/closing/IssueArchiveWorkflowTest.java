package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class IssueArchiveWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "archive_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String ARCHIVE = "/api/issue-archive";
    private static final String REPORT = ARCHIVE + "/report";
    private static final String NORTH = "north-street";
    private static final String EAST = "archive-east";
    private static final String FOREIGN = "archive-foreign";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('archive-other', '其他总部');
            INSERT INTO stores VALUES ('archive-east', 'org-demo', '东街店', 'Asia/Shanghai', '06:00'),
                ('archive-foreign', 'archive-other', '组织外门店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts VALUES ('archive-east-shift', 'archive-east', '夜班', '17:00', '00:30'),
                ('archive-foreign-shift', 'archive-foreign', '夜班', '17:00', '00:30');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'archive-east-manager', 'org-demo', 'archive-east', 'archive-east-manager', '东街店长', role, password_hash
            FROM accounts WHERE id = 'manager';
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'archive-east-worker', 'org-demo', 'archive-east', 'archive-east-worker', '东街店员', role, password_hash
            FROM accounts WHERE id = 'night';
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'archive-foreign-worker', 'archive-other', 'archive-foreign', 'archive-foreign-worker', '组织外店员',
                role, password_hash FROM accounts WHERE id = 'night';

            INSERT INTO issue_reports (id, store_id, reported_by, request_id, business_date, reported_at,
                title, area, note, initial_account_id, initial_shift_id)
            VALUES ('arc-north', 'north-street', 'night', gen_random_uuid(), '2026-06-06', '2026-06-06 19:00+00',
                      '冷柜 50%_标识', '后厨', '北街历史异常', 'night', 'night-shift'),
                ('arc-east', 'archive-east', 'archive-east-worker', gen_random_uuid(), '2026-06-07', '2026-06-07 08:00+00',
                      '东街电源告警', '备餐', '东街异常', 'archive-east-worker', 'archive-east-shift'),
                ('arc-foreign', 'archive-foreign', 'archive-foreign-worker', gen_random_uuid(), '2026-06-06', '2026-06-06 18:00+00',
                      '冷柜 50%_标识', '后厨', '其他组织异常', 'archive-foreign-worker', 'archive-foreign-shift');
            INSERT INTO issues (id, code, report_id, store_id, status, assignee_id, assignee_shift_id, due_at, severity)
            VALUES ('archive-north-issue', 'ARC-NORTH', 'arc-north', 'north-street', 'CLOSED', 'night', 'night-shift',
                      '2026-06-07 19:00+00', 'HIGH'),
                ('archive-east-issue', 'ARC-EAST', 'arc-east', 'archive-east', 'IN_PROGRESS', 'archive-east-worker',
                      'archive-east-shift', '2026-06-08 08:00+00', 'NORMAL'),
                ('archive-foreign-issue', 'ARC-FOREIGN', 'arc-foreign', 'archive-foreign', 'CLOSED', 'archive-foreign-worker',
                      'archive-foreign-shift', '2026-06-07 18:00+00', 'HIGH');

            INSERT INTO issue_reports (id, store_id, reported_by, request_id, business_date, reported_at,
                title, area, note, initial_account_id, initial_shift_id)
            SELECT 'paged-report-' || n, 'north-street', 'night', gen_random_uuid(), DATE '2026-06-07',
                TIMESTAMPTZ '2026-06-07 12:00+00' + n * INTERVAL '1 minute',
                '批次档案 ' || n, '后厨', '分页测试', 'night', 'night-shift'
            FROM generate_series(1, 31) AS n;
            INSERT INTO issues (id, code, report_id, store_id, status, assignee_id, assignee_shift_id, due_at)
            SELECT 'paged-issue-' || n, 'ARC-PAGED-' || n, 'paged-report-' || n, 'north-street', 'CLOSED',
                   'night', 'night-shift', TIMESTAMPTZ '2026-06-08 12:00+00'
            FROM generate_series(1, 31) AS n;
            """);
    }

    @AfterAll
    static void clean(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void filtersByOriginalBusinessDateAndLiteralKeywordWithinTheActorsScope() throws Exception {
        Client hq = login("hq");
        Client manager = login("manager");
        Client eastManager = login("archive-east-manager");
        Client staff = login("night");
        JsonNode literal = search(hq, get(ARCHIVE).param("q", "  %_标识  ").param("from", "2026-06-06")
            .param("through", "2026-06-06").param("severity", "HIGH").param("status", "CLOSED").param("source", "AD_HOC"));
        assertThat(literal.path("total").asInt()).isEqualTo(1);
        JsonNode row = literal.at("/issues/0");
        assertThat(row.path("id").asText()).isEqualTo("archive-north-issue");
        assertThat(row.path("businessDate").asText()).isEqualTo("2026-06-06");
        assertThat(row.path("foundAt").asText()).startsWith("2026-06-06T19:00");
        assertThat(literal.path("stores").valueStream().map(node -> node.path("id").asText()))
            .containsExactlyInAnyOrder(NORTH, EAST);

        assertThat(search(hq, get(ARCHIVE).param("q", "arc-east").param("status", "IN_PROGRESS"))
            .at("/issues/0/id").asText()).isEqualTo("archive-east-issue");
        assertThat(search(manager, get(ARCHIVE).param("q", "ARC-EAST")).path("total").asInt()).isZero();
        assertThat(search(eastManager, get(ARCHIVE).param("q", "后厨")).path("total").asInt()).isZero();
        assertThat(search(hq, get(ARCHIVE).param("q", "50Z标识")).path("total").asInt()).isZero();

        JsonNode first = search(hq, get(ARCHIVE).param("q", "批次档案").param("storeId", NORTH));
        JsonNode second = search(hq, get(ARCHIVE).param("q", "批次档案").param("page", "2"));
        assertThat(first.path("total").asInt()).isEqualTo(31);
        assertThat(first.path("issues").size()).isEqualTo(30);
        assertThat(first.at("/issues/0/code").asText()).isEqualTo("ARC-PAGED-31");
        assertThat(second.path("pageSize").asInt()).isEqualTo(30);
        assertThat(second.path("issues").valueStream().map(item -> item.path("code").asText())).containsExactly("ARC-PAGED-1");

        mvc.perform(get(ARCHIVE).session(staff.session())).andExpect(status().isForbidden());
        mvc.perform(get(ARCHIVE).session(manager.session()).param("storeId", EAST)).andExpect(status().isNotFound());
        mvc.perform(get(ARCHIVE).session(hq.session()).param("storeId", FOREIGN)).andExpect(status().isNotFound());
        mvc.perform(get(ARCHIVE).session(hq.session()).param("page", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(ARCHIVE).session(hq.session()).param("from", "2026-06-08").param("through", "2026-06-07"))
            .andExpect(status().isBadRequest());
        mvc.perform(get(ARCHIVE).session(hq.session()).param("q", "冷".repeat(81))).andExpect(status().isBadRequest());
    }

    @Test
    void returnsEvidenceAndReviewHistoryInAnAuthorizedBatch() throws Exception {
        Client hq = login("hq");
        Client manager = login("manager");
        Client night = login("night");
        String check = read(night, "/api/workspace").at("/inspections/0/id").asText();
        String inspectionPath = "/api/inspections/" + check;
        List<JsonNode> items = read(night, inspectionPath).path("items").valueStream().toList();
        String foundPhoto = attachment("night");
        List<Map<String, String>> answers = items.stream().map(item -> item.equals(items.getFirst())
            ? Map.of("itemId", item.path("id").asText(), "result", "FAIL", "note", "现场有损坏", "attachmentId", foundPhoto)
            : Map.of("itemId", item.path("id").asText(), "result", "PASS")).toList();
        String issueId = write(night, inspectionPath + "/submit", Map.of("items", answers), 200).at("/items/0/issueId").asText();
        String issuePath = "/api/issues/" + issueId;
        String firstPhoto = attachment("night");
        String lastPhoto = attachment("night");
        String firstAttempt = write(night, issuePath + "/attempts", Map.of("note", "第一次整改", "attachmentId", firstPhoto), 200)
            .at("/attempts/0/id").asText();
        write(manager, issuePath + "/attempts/" + firstAttempt + "/review", Map.of("decision", "RETURN", "reason", "边缘仍有缝隙"), 200);
        String lastAttempt = write(night, issuePath + "/attempts", Map.of("note", "第二次整改", "attachmentId", lastPhoto), 200)
            .path("attempts").valueStream().filter(item -> item.path("sequence").asInt() == 2).findFirst().orElseThrow().path("id").asText();
        write(manager, issuePath + "/attempts/" + lastAttempt + "/review", Map.of("decision", "APPROVE"), 200);

        JsonNode batch = write(hq, REPORT, Map.of("issueIds", List.of("archive-east-issue", issueId)), 200);
        assertThat(batch.path("issues").valueStream().map(item -> item.path("id").asText()))
            .containsExactly("archive-east-issue", issueId);
        JsonNode report = batch.at("/issues/1");
        assertThat(report.at("/found/attachmentId").asText()).isEqualTo(foundPhoto);
        assertThat(report.path("attempts").valueStream().map(item -> item.path("attachmentId").asText()))
            .containsExactlyInAnyOrder(firstPhoto, lastPhoto);
        assertThat(report.path("attempts").valueStream().map(item -> item.at("/review/decision").asText()))
            .containsExactlyInAnyOrder("RETURN", "APPROVE");
        assertThat(report.path("timeline").valueStream().map(item -> item.path("type").asText()))
            .containsExactly("CREATED", "FIX_SUBMITTED", "RETURNED", "FIX_RESUBMITTED", "CLOSED");
        assertThat(report.path("status").asText()).isEqualTo("CLOSED");
        assertThat(search(hq, get(ARCHIVE).param("source", "INSPECTION").param("status", "CLOSED")).at("/issues/0/id").asText())
            .isEqualTo(issueId);

        mvc.perform(manager.post(REPORT).content(json.writeValueAsBytes(Map.of("issueIds", List.of(issueId)))))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        JsonNode missing = write(hq, REPORT, Map.of("issueIds", List.of(issueId, "missing-issue")), 404);
        assertThat(write(manager, REPORT, Map.of("issueIds", List.of(issueId, "archive-east-issue")), 404)).isEqualTo(missing);
        assertThat(write(hq, REPORT, Map.of("issueIds", List.of(issueId, "archive-foreign-issue")), 404)).isEqualTo(missing);
        write(hq, REPORT, Map.of("issueIds", List.of(issueId, issueId)), 400);
        write(hq, REPORT, Map.of("issueIds", List.of()), 400);
        write(hq, REPORT, Map.of("issueIds", java.util.Collections.nCopies(11, issueId)), 400);
        write(night, REPORT, Map.of("issueIds", List.of(issueId)), 403);
        mvc.perform(post(REPORT).session(hq.session()).contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("issueIds", List.of(issueId))))).andExpect(status().isForbidden());
    }

    private JsonNode search(Client client, MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request.session(client.session())).andExpect(status().isOk()).andReturn()
            .getResponse().getContentAsByteArray());
    }
}
