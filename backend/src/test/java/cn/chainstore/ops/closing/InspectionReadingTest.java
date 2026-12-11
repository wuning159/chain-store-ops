package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.chainstore.ops.notification.IssueNoticePublisher;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class InspectionReadingTest extends WorkflowTestSupport {
    private static final String SCHEMA = "reading_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PLANNING = "/api/planning";
    private static final String TEMPLATES = PLANNING + "/templates";
    private static final String PLANS = PLANNING + "/plans";
    private static final String NORTH = "north-street";
    private static final String NIGHT_SHIFT = "night-shift";
    private static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    private static final String MEASURED_WEEK = "/api/reports/weekly?weekStart=2026-06-15&storeId=" + NORTH;
    private static final Instant MEASURED_AT = Instant.parse("2026-06-15T10:00:00Z");
    private static final int GLOBAL_SLA_HOURS = 36;
    private static final int COLD_SLA_HOURS = 1;

    @Autowired ClosingGeneration generation;
    @Autowired IssueNoticePublisher notices;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
        properties.add("chainstore.issue.sla-hours", () -> GLOBAL_SLA_HOURS);
    }

    @BeforeAll
    static void seedOtherStore(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        // 用例主动推进时钟和触发逾期扫描，避免定时器抢先生成任务或通知。
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            UPDATE closing_plans SET ends_before = starts_on WHERE id = 'north-street-closing';
            INSERT INTO stores VALUES ('east-street', 'org-demo', '东街店', 'Asia/Shanghai', '06:00');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'east-manager', organization_id, 'east-street', 'east-manager', '东街店店长', role, password_hash
            FROM accounts WHERE id = 'manager';
            """);
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void rejectsInvalidTemplateRules() throws Exception {
        Client hq = login("hq");
        Map<String, Object> numeric = numeric("冷柜温度", "-25", "-18");
        Map<String, Object> manual = manual("台面清洁");
        for (Map<String, Object> invalid : List.of(numeric("无阈值", null, null),
                with(numeric, Map.of("minValue", "0")), with(numeric, Map.of("unit", " ")),
                with(numeric, Map.of("unit", "长".repeat(17))), with(numeric, Map.of("createsIssue", false)),
                with(numeric, Map.of("minValue", "-25.0001")), with(numeric, Map.of("maxValue", "1e2")),
                with(numeric, Map.of("maxValue", "1000000000")), with(numeric, Map.of("issueSlaHours", 721)),
                with(numeric, Map.of("issueSlaHours", new BigDecimal("1.5"))),
                with(manual, Map.of("minValue", "1")), with(manual, Map.of("unit", "°C")),
                with(manual, Map.of("severity", "HIGH")), with(manual, Map.of("issueSlaHours", 1)))) {
            write(hq, TEMPLATES, Map.of("title", "非法规则", "items", List.of(invalid)), 400);
        }
        assertThat(read(hq, PLANNING).path("templates").valueStream().map(row -> row.path("title").asText()))
            .doesNotContain("非法规则");
    }

    @Test
    void validatesReadingsAndSkipsBeforeWritingAndUsesPerItemDeadlines() throws Exception {
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        clock.at.set(MEASURED_AT);
        Client hq = login("hq");
        Client staff = login("night");
        Client manager = login("manager");
        Client outsider = login("east-manager");
        String title = "温度与数值实测";
        publish(hq, title, "2026-06-15", List.of(
            with(numeric("冷柜温度", "-25", "-18"), Map.of("requiresPhotoOnFailure", true,
                "severity", "CRITICAL", "issueSlaHours", COLD_SLA_HOURS)),
            with(numeric("洗消最低温", "70.250", null), Map.of("severity", "HIGH")),
            numeric("温度下边界", "-25", "-18"), numeric("单边上限", null, "-18"),
            numeric("正值下限", "70.250", null),
            with(numeric("可跳过设备", "0", null), Map.of("allowNotApplicable", true)),
            with(manual("可跳过区域"), Map.of("allowNotApplicable", true))));
        String path = inspection(staff, "2026-06-15", title);
        JsonNode items = read(staff, path).path("items");
        assertThat(items.get(0).path("inputType").asText()).isEqualTo("NUMERIC");
        assertThat(items.get(0).path("unit").asText()).isEqualTo("°C");
        assertDecimal(items.get(0), "minValue", "-25");
        assertDecimal(items.get(0), "maxValue", "-18");
        assertThat(items.get(0).path("allowNotApplicable").asBoolean()).isFalse();
        assertThat(items.get(0).path("severity").asText()).isEqualTo("CRITICAL");
        assertThat(items.get(0).path("issueSlaHours").asInt()).isEqualTo(COLD_SLA_HOURS);
        assertThat(items.get(1).path("maxValue").isNull()).isTrue();
        assertThat(items.get(1).path("issueSlaHours").isNull()).isTrue();

        String photo = attachment("night");
        Map<String, Object> cold = answer(items.get(0), Map.of("reading", "-17.999", "note", "温度高于阈值", "attachmentId", photo));
        Map<String, Object> skipped = answer(items.get(5), Map.of("result", NOT_APPLICABLE, "note", "本班未开该设备"));
        List<Map<String, Object>> valid = List.of(cold,
            answer(items.get(1), Map.of("reading", "70.249", "note", "洗消温度偏低")),
            answer(items.get(2), Map.of("reading", "-25")), answer(items.get(3), Map.of("reading", "-18")),
            answer(items.get(4), Map.of("reading", "70.250")), skipped,
            answer(items.get(6), Map.of("result", NOT_APPLICABLE, "note", "区域暂停使用")));

        for (Map<String, Object> invalid : List.of(with(cold, Map.of("result", "PASS")),
                with(cold, Map.of("reading", "-17.9991")), with(cold, Map.of("reading", "1e0")),
                with(cold, Map.of("note", " ")), answer(items.get(0), Map.of("note", "没读数")),
                answer(items.get(0), Map.of("reading", "-17.999", "note", "没照片")),
                answer(items.get(0), Map.of("result", NOT_APPLICABLE, "note", "没有获准不适用")))) {
            rejectAnswer(staff, path, valid, 0, invalid);
        }
        for (Map<String, Object> invalid : List.of(with(skipped, Map.of("note", " ")),
                with(skipped, Map.of("reading", "1")), with(skipped, Map.of("attachmentId", photo)))) {
            rejectAnswer(staff, path, valid, 5, invalid);
        }
        JsonNode pending = read(staff, path);
        assertThat(pending.path("submittedAt").isNull()).isTrue();
        assertThat(pending.path("items").valueStream().toList()).allSatisfy(row -> {
            assertThat(row.path("result").isNull()).isTrue();
            assertThat(row.path("reading").isNull()).isTrue();
            assertThat(row.path("issueId").isNull()).isTrue();
        });
        assertThat(jdbc.queryForObject("SELECT claimed_at IS NULL FROM attachments WHERE id = ?", Boolean.class, photo)).isTrue();

        JsonNode sent = write(staff, path + "/submit", Map.of("items", valid), 200);
        assertThat(sent.path("status").asText()).isEqualTo("SUBMITTED");
        JsonNode done = sent.path("items");
        assertThat(done.valueStream().map(row -> row.path("result").asText()))
            .containsExactly("FAIL", "FAIL", "PASS", "PASS", "PASS", NOT_APPLICABLE, NOT_APPLICABLE);
        assertDecimal(done.get(0), "reading", "-17.999");
        assertDecimal(done.get(1), "reading", "70.249");
        assertDecimal(done.get(4), "reading", "70.250");
        assertThat(done.get(0).path("attachmentId").asText()).isEqualTo(photo);
        assertThat(done.get(5).path("note").asText()).isEqualTo("本班未开该设备");
        assertThat(done.get(5).path("reading").isNull()).isTrue();
        assertThat(done.get(5).path("attachmentId").isNull()).isTrue();
        assertThat(done.get(5).path("issueId").isNull()).isTrue();
        assertThat(done.get(6).path("issueId").isNull()).isTrue();
        write(staff, path + "/submit", Map.of("items", valid), 409);
        assertThat(read(staff, path).path("items")).isEqualTo(done);

        String criticalId = done.get(0).path("issueId").asText();
        String highId = done.get(1).path("issueId").asText();
        String criticalPath = "/api/issues/" + criticalId;
        JsonNode critical = read(hq, criticalPath);
        Instant shortDue = MEASURED_AT.plus(COLD_SLA_HOURS, ChronoUnit.HOURS);
        Instant globalDue = MEASURED_AT.plus(GLOBAL_SLA_HOURS, ChronoUnit.HOURS);
        assertIssue(critical, "CRITICAL", shortDue);
        assertIssue(read(hq, "/api/issues/" + highId), "HIGH", globalDue);
        JsonNode source = critical.path("inspection");
        assertDecimal(source, "reading", "-17.999");
        assertDecimal(source, "minValue", "-25");
        assertDecimal(source, "maxValue", "-18");
        assertThat(source.path("unit").asText()).isEqualTo("°C");
        assertThat(critical.at("/found/attachmentId").asText()).isEqualTo(photo);
        mvc.perform(get(path).session(outsider.session())).andExpect(status().isNotFound());
        mvc.perform(get(criticalPath).session(outsider.session())).andExpect(status().isNotFound());
        assertThat(read(outsider, "/api/follow-up").path("issues").isEmpty()).isTrue();

        JsonNode adHoc = write(staff, "/api/issues/reports", Map.of("requestId", UUID.randomUUID().toString(),
            "title", "临时设备故障", "area", "后厨", "note", "现场发现", "accountId", "night", "shiftId", NIGHT_SHIFT), 200);
        assertIssue(adHoc, "NORMAL", globalDue);
        assertThat(adHoc.path("inspection").isNull()).isTrue();
        JsonNode weekly = read(hq, MEASURED_WEEK).path("summary");
        assertThat(weekly.path("onTimeCount").asLong()).isOne();
        assertThat(weekly.path("issueCount").asLong()).isEqualTo(2);
        assertThat(weekly.path("adHocIssueCount").asLong()).isOne();

        clock.at.set(shortDue);
        notices.sweepOverdue();
        assertThat(overdueNotices(manager)).doesNotContain(criticalId, highId);
        clock.at.set(shortDue.plus(1, ChronoUnit.MINUTES));
        notices.sweepOverdue();
        notices.sweepOverdue();
        assertThat(overdueNotices(manager)).containsExactly(criticalId);
        JsonNode overdue = read(hq, "/api/follow-up?overdueOnly=true").path("issues");
        assertThat(overdue.size()).isOne();
        assertThat(overdue.get(0).path("id").asText()).isEqualTo(criticalId);
        assertIssue(overdue.get(0), "CRITICAL", shortDue);
    }

    @Test
    void keepsIssuedRulesWhenThePlanSwitchesVersions() throws Exception {
        Instant firstDay = Instant.parse("2026-06-22T10:00:00Z");
        clock.at.set(firstDay);
        Client hq = login("hq");
        Client staff = login("night");
        String title = "版本冻结验证";
        Map<String, Object> oldRule = with(numeric("冷冻区温度", null, "0"), Map.of("severity", "HIGH", "issueSlaHours", 2));
        String template = publish(hq, title, "2026-06-22", List.of(oldRule, manual("台面无杂物")));
        String originalPath = inspection(staff, "2026-06-22", title);
        String plan = read(hq, PLANNING).path("plans").valueStream()
            .filter(row -> row.path("templateId").asText().equals(template)).findFirst().orElseThrow().path("id").asText();
        Map<String, Object> updatedRule = with(oldRule, Map.of("unit", "°F", "maxValue", "10", "severity", "CRITICAL", "issueSlaHours", 4));
        update(hq, TEMPLATES + "/" + template, Map.of("title", title, "items", List.of(updatedRule, manual("台面无杂物")),
            "expectedVersion", 1));
        update(hq, PLANS + "/" + plan + "/version", Map.of("templateVersion", 2));

        JsonNode original = read(staff, originalPath).path("items");
        assertThat(original.get(0).path("unit").asText()).isEqualTo("°C");
        assertDecimal(original.get(0), "maxValue", "0");
        assertThat(original.get(1).path("inputType").asText()).isEqualTo("PASS_FAIL");
        assertThat(original.get(1).path("severity").asText()).isEqualTo("NORMAL");
        JsonNode failed = write(staff, originalPath + "/submit", Map.of("items", List.of(
            answer(original.get(0), Map.of("reading", "5", "note", "超过原模板上限")),
            answer(original.get(1), Map.of("result", "PASS")))), 200).at("/items/0");
        assertThat(failed.path("result").asText()).isEqualTo("FAIL");
        String issuePath = "/api/issues/" + failed.path("issueId").asText();

        clock.at.set(firstDay.plus(1, ChronoUnit.DAYS));
        generation.generate();
        String revisedPath = inspection(staff, "2026-06-23", title);
        JsonNode revised = read(staff, revisedPath).path("items");
        assertThat(revised.get(0).path("unit").asText()).isEqualTo("°F");
        assertDecimal(revised.get(0), "maxValue", "10");
        assertThat(revised.get(0).path("severity").asText()).isEqualTo("CRITICAL");
        assertThat(revised.get(0).path("issueSlaHours").asInt()).isEqualTo(4);
        JsonNode passed = write(staff, revisedPath + "/submit", Map.of("items", List.of(
            answer(revised.get(0), Map.of("reading", "5")), answer(revised.get(1), Map.of("result", "PASS")))), 200).at("/items/0");
        assertThat(passed.path("result").asText()).isEqualTo("PASS");
        assertThat(passed.path("issueId").isNull()).isTrue();
        assertThat(read(staff, originalPath).at("/items/0")).isEqualTo(failed);
        assertIssue(read(hq, issuePath), "HIGH", firstDay.plus(2, ChronoUnit.HOURS));
    }

    private String publish(Client hq, String title, String date, List<Map<String, Object>> items) throws Exception {
        write(hq, TEMPLATES, Map.of("title", title, "items", items), 204);
        String template = read(hq, PLANNING).path("templates").valueStream()
            .filter(row -> row.path("title").asText().equals(title)).findFirst().orElseThrow().path("id").asText();
        write(hq, PLANS, Map.of("templateId", template, "templateVersion", 1, "storeId", NORTH,
            "shiftId", NIGHT_SHIFT, "startsOn", date), 204);
        return template;
    }

    private String inspection(Client staff, String date, String title) throws Exception {
        JsonNode row = read(staff, "/api/workspace?businessDate=" + date).path("inspections").valueStream()
            .filter(check -> check.path("title").asText().equals(title)).findFirst().orElseThrow();
        return "/api/inspections/" + row.path("id").asText();
    }

    private void rejectAnswer(Client staff, String path, List<Map<String, Object>> valid, int position,
                              Map<String, Object> invalid) throws Exception {
        List<Map<String, Object>> submission = new ArrayList<>(valid);
        submission.set(position, invalid);
        write(staff, path + "/submit", Map.of("items", submission), 400);
    }

    private void update(Client client, String path, Map<String, ?> payload) throws Exception {
        mvc.perform(put(path).session(client.session()).header(client.header(), client.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload)))
            .andExpect(status().isNoContent());
    }

    private List<String> overdueNotices(Client manager) throws Exception {
        return read(manager, "/api/notifications").path("items").valueStream()
            .filter(row -> row.path("kind").asText().equals("ISSUE_OVERDUE"))
            .map(row -> row.path("issueId").asText()).toList();
    }

    private static Map<String, Object> numeric(String title, String min, String max) {
        Map<String, Object> item = with(manual(title), Map.of("createsIssue", true, "inputType", "NUMERIC", "unit", "°C"));
        if (min != null) item.put("minValue", min);
        if (max != null) item.put("maxValue", max);
        return item;
    }

    private static Map<String, Object> manual(String title) {
        return Map.of("title", title, "area", "后厨", "createsIssue", false, "requiresPhotoOnFailure", false);
    }

    private static Map<String, Object> answer(JsonNode item, Map<String, ?> values) {
        return with(Map.of("itemId", item.path("id").asText()), values);
    }

    private static Map<String, Object> with(Map<String, ?> previous, Map<String, ?> overrides) {
        Map<String, Object> changed = new HashMap<>(previous);
        changed.putAll(overrides);
        return changed;
    }

    private static void assertIssue(JsonNode issue, String level, Instant due) {
        assertThat(issue.path("severity").asText()).isEqualTo(level);
        assertThat(OffsetDateTime.parse(issue.path("dueAt").asText()).toInstant()).isEqualTo(due);
    }

    private static void assertDecimal(JsonNode row, String field, String expected) {
        assertThat(row.path(field).isTextual()).as(field).isTrue();
        assertThat(new BigDecimal(row.path(field).asText())).isEqualByComparingTo(expected);
    }
}
