package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.chainstore.ops.ChainStoreApplication;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class InspectionSchedulingTest extends WorkflowTestSupport {
    private static final String SCHEMA = "schedule_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String WEEK = "/api/reports/weekly?weekStart=2026-07-06";
    private static final String NORTH = "north-street";
    private static final String WEST = "west-street";
    private static final String CLEANING = "清洗制冰机";
    private static final String EXEMPT = "EXEMPT";
    private static final String CLOSED = "CLOSED";
    private static final int GENERATION_TIMEOUT_SECONDS = 60;

    @Autowired ClosingGeneration generation;
    @Autowired Environment environment;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void fixtures(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        // 由测试控制派单入口和时钟，避免常规后台定时器提前补发目标日期。
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            UPDATE closing_plans SET ends_before = starts_on WHERE id = 'north-street-closing';
            INSERT INTO stores VALUES ('west-street', 'org-demo', '西街店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts VALUES ('west-night', 'west-street', '夜班', '17:00', '00:30');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'west-night', organization_id, 'west-street', 'west-night', '西街店夜班店员', role, password_hash
            FROM accounts WHERE id = 'night';
            INSERT INTO staff_shifts VALUES ('west-night', 'west-street', 'west-night');
            INSERT INTO organizations VALUES ('org-other', '其他总部');
            INSERT INTO stores VALUES ('other-shop', 'org-other', '其他组织门店', 'UTC', '05:00');
            INSERT INTO accounts (id, organization_id, username, display_name, role, password_hash)
            SELECT 'other-hq', 'org-other', 'other-hq', '其他组织总部', role, password_hash
            FROM accounts WHERE id = 'hq';
            """);
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @AfterEach
    void endScenarioPlans() {
        // 各用例独立推进时间，让本用例的计划停在已验证的历史范围内。
        jdbc.update("""
            UPDATE closing_plans p SET ends_before = GREATEST(p.starts_on, (
                SELECT max(i.business_date) + 1 FROM inspections i WHERE i.plan_id = p.id
            )) WHERE p.ends_before IS NULL
            """);
    }

    @Test
    void dispatchesExactlyThreeWeeklyChecksAcrossClosureAndRestarts() throws Exception {
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        setTime("2026-07-06T10:00:00Z");
        Client hq = login("hq");
        Client night = login("night");
        Client westNight = login("west-night");
        Client manager = login("manager");
        String template = template(hq, CLEANING);
        Map<String, Object> weekly = Map.of("frequency", "WEEKLY", "weekdays", List.of(1, 4));
        publish(hq, template, NORTH, "night-shift", "2026-07-06", weekly, 204);
        publish(hq, template, WEST, "west-night", "2026-07-06", weekly, 204);
        exempt(hq, NORTH, "2026-07-09", CLOSED, 204);
        JsonNode overview = read(hq, "/api/planning");
        assertThat(overview.path("plans").valueStream().filter(plan -> plan.path("title").asText().equals(CLEANING)).toList())
            .allSatisfy(plan -> {
                assertThat(plan.path("frequency").asText()).isEqualTo("WEEKLY");
                assertThat(plan.path("weekdays").valueStream().map(JsonNode::asInt).toList()).containsExactly(1, 4);
                assertThat(plan.path("monthDay").isNull()).isTrue();
            }).hasSize(2);
        JsonNode exemption = overview.path("exemptions").valueStream()
            .filter(row -> row.path("businessDate").asText().equals("2026-07-09")).findFirst().orElseThrow();
        assertThat(exemption.path("storeId").asText()).isEqualTo(NORTH);
        assertThat(exemption.path("kind").asText()).isEqualTo(CLOSED);
        assertStats(read(hq, WEEK).path("summary"), 0, 0, 0, 2);
        pass(night, check(night, "2026-07-06", CLEANING));
        assertStats(read(hq, WEEK).path("summary"), 1, 0, 0, 1);

        setTime("2026-07-07T10:00:00Z");
        generation.generate();
        assertThat(checks(hq, "2026-07-07", CLEANING)).isEmpty();
        setTime("2026-07-08T10:00:00Z");
        JsonNode issue = write(night, "/api/issues/reports", Map.of("requestId", UUID.randomUUID().toString(),
            "title", "制冰机排水故障", "area", "后厨", "note", "制冰机下方出现积水", "accountId", "night",
            "shiftId", "night-shift"), 200);
        assertThat(issue.path("businessDate").asText()).isEqualTo("2026-07-08");
        String issuePath = "/api/issues/" + issue.path("id").asText();

        setTime("2026-07-08T21:59:00Z");
        try (ConfigurableApplicationContext running = startApplication(SCHEMA)) {
            assertThat(running.isActive()).isTrue();
            assertThat(checks(hq, "2026-07-09", CLEANING)).isEmpty();
        }
        setTime("2026-07-08T22:00:00Z");
        try (ConfigurableApplicationContext restarted = startApplication(SCHEMA)) {
            JsonNode westThursday = check(westNight, "2026-07-09", CLEANING);
            assertThat(restarted.isActive()).isTrue();
            assertThat(dueAt(westThursday)).isEqualTo(Instant.parse("2026-07-09T16:30:00Z"));
            assertThat(checks(night, "2026-07-09", CLEANING)).isEmpty();
            assertStats(read(hq, WEEK).at("/daily/3/stats"), 0, 0, 0, 1);
            assertThat(read(night, "/api/workspace").path("issues").valueStream().map(row -> row.path("id").asText()))
                .contains(issue.path("id").asText());

            setTime("2026-07-09T10:00:00Z");
            JsonNode reviewed = write(night, issuePath + "/attempts", Map.of("note", "排水管已清理",
                "attachmentId", attachment("night")), 200);
            String reviewPath = issuePath + "/attempts/" + reviewed.at("/attempts/0/id").asText() + "/review";
            JsonNode repaired = write(manager, reviewPath, Map.of("decision", "APPROVE"), 200);
            assertThat(repaired.path("status").asText()).isEqualTo("CLOSED");
            assertThat(repaired.path("businessDate").asText()).isEqualTo("2026-07-08");

            setTime("2026-07-09T17:00:00Z");
            pass(westNight, westThursday);
            releaseTogether(generation, restarted.getBean(ClosingGeneration.class));
        }

        setTime("2026-07-12T18:00:00Z");
        try (ConfigurableApplicationContext restarted = startApplication(SCHEMA)) {
            releaseTogether(generation, restarted.getBean(ClosingGeneration.class));
            generation.generate();
            assertThat(jdbc.queryForList("""
                SELECT store_id || ':' || business_date::text FROM inspections
                WHERE title = ? AND business_date BETWEEN DATE '2026-07-06' AND DATE '2026-07-12'
                ORDER BY store_id, business_date
                """, String.class, CLEANING)).containsExactly("north-street:2026-07-06", "west-street:2026-07-06", "west-street:2026-07-09");
        }
        Instant mondayDeadline = Instant.parse("2026-07-06T16:30:00Z");
        assertThat(dueAt(check(hq, "2026-07-06", CLEANING, NORTH))).isEqualTo(mondayDeadline);
        assertThat(dueAt(check(hq, "2026-07-06", CLEANING, WEST))).isEqualTo(mondayDeadline);
        JsonNode report = read(hq, WEEK);
        JsonNode selectedNorth = read(hq, WEEK + "&storeId=" + NORTH);
        JsonNode selectedWest = read(hq, WEEK + "&storeId=" + WEST);
        JsonNode forManager = read(manager, WEEK);
        JsonNode all = report.path("summary");
        assertStats(all, 1, 1, 1, 0);
        assertStats(selectedNorth.path("summary"), 1, 0, 0, 0);
        assertStats(selectedWest.path("summary"), 0, 1, 1, 0);
        assertThat(forManager.path("summary")).isEqualTo(selectedNorth.path("summary"));
        assertThat(forManager.path("byStore").valueStream().map(row -> row.path("storeId").asText())).containsExactly(NORTH);
        assertThat(report.path("byStore").valueStream().map(row -> row.path("stats")))
            .containsExactlyInAnyOrder(selectedNorth.path("summary"), selectedWest.path("summary"));
        assertStats(report.at("/daily/0/stats"), 1, 0, 1, 0);
        assertStats(report.at("/daily/3/stats"), 0, 1, 0, 0);
        assertStats(selectedNorth.at("/daily/3/stats"), 0, 0, 0, 0);
        assertThat(report.path("daily").size()).isEqualTo(7);
        for (int index : List.of(1, 2, 4, 5, 6)) {
            assertStats(report.path("daily").get(index).path("stats"), 0, 0, 0, 0);
        }
        assertThat(all.path("issueCount").asLong()).isZero();
        assertThat(all.path("adHocIssueCount").asLong()).isOne();
        assertThat(all.path("openAdHocIssueCount").asLong()).isZero();
        assertThat(report.at("/daily/2/stats/adHocIssueCount").asLong()).isOne();
        assertThat(report.at("/daily/3/stats/adHocIssueCount").asLong()).isZero();
        assertThat(selectedWest.path("summary").path("adHocIssueCount").asLong()).isZero();
        mvc.perform(get(WEEK + "&storeId=" + WEST).session(manager.session())).andExpect(status().isNotFound());
    }

    @Test
    void honorsShortMonthsAndPreservesIssuedChecksWhenExemptionsAreChanged() throws Exception {
        setTime("2027-01-31T04:00:00Z");
        Client hq = login("hq");
        Client night = login("night");
        Client manager = login("manager");
        Client other = login("other-hq");
        String monthly = template(hq, "月度设备保养");
        String daily = template(hq, "旧式每日检查");
        publish(hq, monthly, NORTH, "night-shift", "2027-01-31", Map.of("frequency", "MONTHLY", "monthDay", 31), 204);
        publish(hq, daily, NORTH, "night-shift", "2027-01-31", Map.of(), 204);
        JsonNode dailyIssued = check(night, "2027-01-31", "旧式每日检查");
        String dailyPath = "/api/inspections/" + dailyIssued.path("id").asText();
        JsonNode original = read(night, dailyPath);
        exempt(hq, NORTH, "2027-01-31", CLOSED, 204);
        exempt(hq, NORTH, "2027-01-31", EXEMPT, 204);
        removeExemption(hq, NORTH, "2027-01-31", 400);
        assertThat(read(night, dailyPath)).isEqualTo(original);

        exempt(manager, NORTH, "2027-02-01", EXEMPT, 403);
        exempt(night, NORTH, "2027-02-01", EXEMPT, 403);
        mvc.perform(get("/api/planning").session(manager.session())).andExpect(status().isForbidden());
        exempt(hq, "other-shop", "2027-02-01", CLOSED, 404);
        removeExemption(hq, "other-shop", "2027-02-01", 404);
        exempt(other, "other-shop", "2027-02-01", CLOSED, 204);
        assertThat(read(hq, "/api/planning").path("exemptions").valueStream().map(row -> row.path("storeId").asText()))
            .containsExactly(NORTH);
        exempt(hq, NORTH, "2027-02-01", EXEMPT, 204);
        removeExemption(hq, NORTH, "2027-02-01", 204);

        setTime("2027-02-01T04:00:00Z");
        generation.generate();
        assertThat(checks(night, "2027-02-01", "旧式每日检查")).hasSize(1);
        assertThat(read(night, dailyPath).path("status").asText()).isEqualTo("OVERDUE");
        exempt(hq, NORTH, "2027-01-31", CLOSED, 400);
        removeExemption(hq, NORTH, "2027-01-31", 400);
        JsonNode history = read(hq, "/api/reports/weekly?weekStart=2027-01-31&storeId=" + NORTH);
        assertStats(history.path("summary"), 0, 0, 2, 0);
        JsonNode plans = read(hq, "/api/planning").path("plans");
        JsonNode dailyPlan = plans.valueStream().filter(row -> row.path("title").asText().equals("旧式每日检查"))
            .findFirst().orElseThrow();
        assertThat(dailyPlan.path("frequency").asText()).isEqualTo("DAILY");
        assertThat(plans.valueStream().filter(row -> row.path("title").asText().equals("月度设备保养")).findFirst().orElseThrow()
            .path("monthDay").asInt()).isEqualTo(31);
        write(hq, "/api/planning/plans/" + dailyPlan.path("id").asText() + "/stop", Map.of(), 204);

        setTime("2027-03-31T04:00:00Z");
        releaseTogether(generation, generation);
        assertThat(jdbc.queryForList("SELECT business_date::text FROM inspections WHERE title = ? ORDER BY business_date",
            String.class, "月度设备保养")).containsExactly("2027-01-31", "2027-03-31");
    }

    @Test
    void checksScheduleInputsAndExemptsEveryRoundInTheStoreBusinessDay() throws Exception {
        setTime("2026-08-02T09:59:00Z");
        Client hq = login("hq");
        String title = "分轮清洁核查";
        String template = template(hq, title);
        for (Map<String, ?> invalid : List.of(Map.of("frequency", "WEEKLY"),
                Map.of("frequency", "WEEKLY", "weekdays", List.of(1, 1)),
                Map.of("frequency", "WEEKLY", "weekdays", List.of(0, 8)),
                Map.of("frequency", "MONTHLY", "monthDay", 32), Map.of("frequency", "MONTHLY"),
                Map.of("frequency", "DAILY", "monthDay", 1), Map.of("frequency", "MONTHLY", "monthDay", 1, "weekdays", List.of(1)))) {
            publish(hq, template, NORTH, "night-shift", "2026-08-03", invalid, 400);
        }
        jdbc.update("UPDATE stores SET zone_id = 'America/New_York', business_day_start = TIME '06:00' WHERE id = 'other-shop'");
        Client other = login("other-hq");
        setTime("2026-08-03T09:59:00Z");
        exempt(other, "other-shop", "2026-08-02", EXEMPT, 204);
        setTime("2026-08-03T10:00:00Z");
        exempt(other, "other-shop", "2026-08-02", CLOSED, 400);
        exempt(hq, NORTH, "2026-08-04", EXEMPT, 204);
        List<Map<String, String>> rounds = List.of(Map.of("name", "上午复核", "startsAt", "07:00", "endsAt", "08:00"),
            Map.of("name", "晚间复核", "startsAt", "19:00", "endsAt", "20:00"));
        publish(hq, template, NORTH, "night-shift", "2026-08-04",
            Map.of("inspectionType", "ROUTINE", "rounds", rounds, "frequency", "WEEKLY", "weekdays", List.of(2, 3)), 204);
        setTime("2026-08-03T21:59:00Z");
        generation.generate();
        assertThat(checks(hq, "2026-08-04", title)).isEmpty();
        setTime("2026-08-03T22:00:00Z");
        generation.generate();
        try {
            changeNorthCutoff(hq, "06:30");
            // 切换时间推迟后该日期又变成未来，已经计算的免检仍无法撤销。
            removeExemption(hq, NORTH, "2026-08-04", 400);
        } finally {
            changeNorthCutoff(hq, "06:00");
        }
        setTime("2026-08-04T22:00:00Z");
        generation.generate();
        assertThat(checks(hq, "2026-08-04", title)).isEmpty();
        assertThat(checks(hq, "2026-08-05", title).stream().map(row -> row.path("roundName").asText()))
            .containsExactly("上午复核", "晚间复核");

        setTime("2026-08-05T22:00:00Z");
        String planId = read(hq, "/api/planning").path("plans").valueStream()
            .filter(row -> row.path("title").asText().equals(title)).findFirst().orElseThrow().path("id").asText();
        write(hq, "/api/planning/plans/" + planId + "/stop", Map.of(), 204);
        generation.generate();
        assertThat(checks(hq, "2026-08-06", title)).isEmpty();
        setTime("2026-08-06T22:00:00Z");
        try {
            // 停用前最后一天因周期跳过，旧轮次已经不会生成，可以调整切换时间。
            changeNorthCutoff(hq, "07:30");
        } finally {
            changeNorthCutoff(hq, "06:00");
        }
    }

    @Test
    void migratesVersionElevenDailyPlanAndKeepsItsOriginalSnapshot() {
        String schema = SCHEMA + "_v11";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(schemaUrl(schema),
            environment.getRequiredProperty("spring.datasource.username"), environment.getRequiredProperty("spring.datasource.password"));
        JdbcTemplate legacy = new JdbcTemplate(dataSource);
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).target("11").load().migrate();
            legacy.execute("""
                INSERT INTO organizations VALUES ('v11-org', '原总部');
                INSERT INTO stores VALUES ('v11-store', 'v11-org', '原门店', 'Asia/Shanghai', '06:00');
                INSERT INTO store_shifts VALUES ('v11-shift', 'v11-store', '当前班次', '17:00', '00:30');
                INSERT INTO closing_plans (id, store_id, shift_id, title, template_version, starts_on)
                VALUES ('v11-plan', 'v11-store', 'v11-shift', '原有每日计划', 1, DATE '2026-01-03');
                INSERT INTO closing_plan_items VALUES ('v11-plan', 1, 1, '原计划检查项', '后厨', false, false);
                INSERT INTO inspections (id, plan_id, store_id, shift_id, business_date, title, shift_name, template_version, due_at)
                VALUES ('v11-check', 'v11-plan', 'v11-store', 'v11-shift', DATE '2026-01-04', '旧标题', '原班次', 1, '2026-01-04T22:00:00+08:00');
                """);
            setTime("2026-01-06T09:00:00Z");
            try (ConfigurableApplicationContext upgraded = startApplication(schema)) {
                assertThat(upgraded.isActive()).isTrue();
                assertThat(legacy.queryForList("""
                    SELECT business_date::text || ':' || title || ':' || shift_name FROM inspections
                    WHERE plan_id = 'v11-plan' ORDER BY business_date
                    """, String.class)).containsExactly("2026-01-04:旧标题:原班次",
                        "2026-01-05:原有每日计划:当前班次", "2026-01-06:原有每日计划:当前班次");
                assertThat(legacy.queryForObject("SELECT due_at FROM inspections WHERE id = 'v11-check'", OffsetDateTime.class)
                    .toInstant()).isEqualTo(Instant.parse("2026-01-04T14:00:00Z"));
            }
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private ConfigurableApplicationContext startApplication(String schema) {
        Map<String, Object> properties = Map.of("spring.datasource.url", schemaUrl(schema),
            "spring.datasource.username", environment.getRequiredProperty("spring.datasource.username"),
            "spring.datasource.password", environment.getRequiredProperty("spring.datasource.password"),
            "spring.datasource.hikari.maximum-pool-size", "3", "spring.flyway.default-schema", schema,
            "CHAINSTORE_DEMO_PASSWORD", PASSWORD);
        return new SpringApplicationBuilder(ChainStoreApplication.class).profiles("demo").registerShutdownHook(false)
            .initializers(context -> {
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("scheduleTest", properties));
                ((GenericApplicationContext) context).registerBean("scheduleTestClock", Clock.class, () -> clock,
                    definition -> definition.setPrimary(true));
            }).run("--server.address=127.0.0.1", "--server.port=0", "--spring.main.banner-mode=off");
    }

    private String schemaUrl(String schema) {
        return environment.getRequiredProperty("spring.datasource.url").replace("currentSchema=" + SCHEMA, "currentSchema=" + schema);
    }

    private void setTime(String instant) {
        clock.at.set(Instant.parse(instant));
    }

    private String template(Client hq, String title) throws Exception {
        write(hq, "/api/planning/templates", Map.of("title", title, "items", List.of(Map.of("title", "确认作业完成",
            "area", "后厨", "createsIssue", false, "requiresPhotoOnFailure", false))), 204);
        return read(hq, "/api/planning").path("templates").valueStream().filter(row -> row.path("title").asText().equals(title))
            .findFirst().orElseThrow().path("id").asText();
    }

    private void publish(Client hq, String template, String store, String shift, String startsOn,
                         Map<String, ?> schedule, int expected) throws Exception {
        Map<String, Object> payload = new HashMap<>(Map.of("templateId", template, "templateVersion", 1,
            "storeId", store, "shiftId", shift, "startsOn", startsOn));
        payload.putAll(schedule);
        write(hq, "/api/planning/plans", payload, expected);
    }

    private void exempt(Client client, String store, String date, String kind, int expected) throws Exception {
        mvc.perform(put(exemptionPath(store, date)).session(client.session()).header(client.header(), client.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("kind", kind))))
            .andExpect(status().is(expected));
    }

    private void removeExemption(Client client, String store, String date, int expected) throws Exception {
        mvc.perform(delete(exemptionPath(store, date)).session(client.session()).header(client.header(), client.token()))
            .andExpect(status().is(expected));
    }

    private void changeNorthCutoff(Client hq, String cutoff) throws Exception {
        mvc.perform(put("/api/admin/stores/" + NORTH).session(hq.session()).header(hq.header(), hq.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("name", "北街店",
                "zoneId", "Asia/Shanghai", "businessDayStart", cutoff)))).andExpect(status().isNoContent());
    }

    private static String exemptionPath(String store, String date) {
        return "/api/planning/stores/" + store + "/exemptions/" + date;
    }

    private List<JsonNode> checks(Client actor, String date, String title) throws Exception {
        return read(actor, "/api/workspace?businessDate=" + date).path("inspections").valueStream()
            .filter(row -> row.path("title").asText().equals(title)).toList();
    }

    private JsonNode check(Client actor, String date, String title) throws Exception {
        List<JsonNode> matches = checks(actor, date, title);
        assertThat(matches).hasSize(1);
        return matches.getFirst();
    }

    private JsonNode check(Client actor, String date, String title, String store) throws Exception {
        return checks(actor, date, title).stream().filter(row -> row.path("storeId").asText().equals(store)).findFirst().orElseThrow();
    }

    private void pass(Client actor, JsonNode check) throws Exception {
        String path = "/api/inspections/" + check.path("id").asText();
        List<Map<String, String>> items = read(actor, path).path("items").valueStream()
            .map(item -> Map.of("itemId", item.path("id").asText(), "result", "PASS")).toList();
        write(actor, path + "/submit", Map.of("items", items), 200);
    }

    private static void assertStats(JsonNode stats, long onTime, long late, long missed, long pending) {
        assertThat(stats.path("onTimeCount").asLong()).isEqualTo(onTime);
        assertThat(stats.path("lateCount").asLong()).isEqualTo(late);
        assertThat(stats.path("missedCount").asLong()).isEqualTo(missed);
        assertThat(stats.path("pendingCount").asLong()).isEqualTo(pending);
    }

    private static Instant dueAt(JsonNode check) {
        return OffsetDateTime.parse(check.path("dueAt").asText()).toInstant();
    }

    private static void releaseTogether(ClosingGeneration firstGeneration, ClosingGeneration secondGeneration) throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch start = new CountDownLatch(1);
            Future<?> first = pool.submit(() -> {
                start.await();
                firstGeneration.generate();
                return null;
            });
            Future<?> second = pool.submit(() -> {
                start.await();
                secondGeneration.generate();
                return null;
            });
            start.countDown();
            first.get(GENERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            second.get(GENERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }
}
