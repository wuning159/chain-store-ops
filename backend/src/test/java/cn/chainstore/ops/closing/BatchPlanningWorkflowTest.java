package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
class BatchPlanningWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "batch_plan_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PLANNING = "/api/planning";
    private static final String PLANS = PLANNING + "/plans";
    private static final String BATCH = PLANS + "/batch";
    private static final String BATCH_VERSION = BATCH + "/version";
    private static final String TEMPLATES = PLANNING + "/templates";
    private static final String GROUP = "batch-group";
    private static final String OTHER_GROUP = "outside-batch-group";
    private static final String FOREIGN_GROUP = "foreign-batch-group";
    private static final String NORTH = "north-street";
    private static final String WEST = "batch-west";
    private static final String OUTSIDE = "batch-outside";
    private static final String NORTH_SHIFT = "night-shift";
    private static final String WEST_SHIFT = "batch-west-shift";
    private static final String OUTSIDE_SHIFT = "batch-outside-shift";
    private static final String MONDAY = "2026-07-06";
    private static final String SUNDAY = "2026-07-05";
    private static final String TUESDAY = "2026-07-07";

    @Autowired ClosingGeneration generation;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        jdbc.execute("""
            UPDATE closing_plans SET ends_before = starts_on WHERE id = 'north-street-closing';
            INSERT INTO organizations VALUES ('batch-foreign', '其他组织');
            INSERT INTO stores VALUES ('batch-west', 'org-demo', '西岸门店', 'America/Los_Angeles', '08:00'),
                ('batch-outside', 'org-demo', '组外门店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts VALUES ('batch-west-shift', 'batch-west', '西岸晚班', '16:00', '23:15'),
                ('batch-outside-shift', 'batch-outside', '组外班次', '08:00', '18:00');
            INSERT INTO store_groups VALUES ('batch-group', 'org-demo', '测试片区'),
                ('outside-batch-group', 'org-demo', '同组织其他片区'),
                ('foreign-batch-group', 'batch-foreign', '其他组织片区');
            INSERT INTO store_group_members VALUES ('north-street', 'batch-group', 'org-demo'),
                ('batch-west', 'batch-group', 'org-demo'), ('batch-outside', 'outside-batch-group', 'org-demo');
            INSERT INTO accounts (id, organization_id, username, display_name, role, password_hash, group_id)
            SELECT 'batch-supervisor', 'org-demo', 'batch.supervisor', '批量督导', 'SUPERVISOR', password_hash, 'batch-group'
            FROM accounts WHERE id = 'hq';
            """);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void keepsTheOverviewAndBatchWritesInsideTheChosenGroup() throws Exception {
        clock.at.set(Instant.parse("2026-06-20T04:00:00Z"));
        Client hq = login("hq");
        Client supervisor = login("batch.supervisor");
        Client manager = login("manager");
        String title = "片区范围验收";
        String template = createTemplate(hq, title);
        Map<String, Object> outside = plan(template, OUTSIDE, OUTSIDE_SHIFT, "2026-06-20");
        write(hq, PLANS, outside, 204);
        JsonNode full = read(hq, PLANNING);
        String outsidePlan = full.path("plans").valueStream().filter(row -> row.path("storeId").asText().equals(OUTSIDE))
            .findFirst().orElseThrow().path("id").asText();
        write(hq, PLANS + "/" + outsidePlan + "/stop", Map.of(), 204);
        update(hq, PLANNING + "/stores/" + OUTSIDE + "/exemptions/2026-06-21", Map.of("kind", "EXEMPT"), 204);
        JsonNode scoped = read(supervisor, PLANNING);
        assertThat(texts(scoped.path("groups"), "id")).containsExactly(GROUP);
        assertThat(texts(scoped.path("stores"), "id")).containsExactlyInAnyOrder(NORTH, WEST);
        assertThat(texts(scoped.path("shifts"), "storeId")).containsOnly(NORTH, WEST);
        assertThat(texts(scoped.path("plans"), "id")).doesNotContain(outsidePlan);
        assertThat(texts(scoped.path("exemptions"), "storeId")).doesNotContain(OUTSIDE);
        assertThat(texts(scoped.path("templates"), "id")).contains(template);

        Map<String, Object> north = plan(template, NORTH, NORTH_SHIFT, "2026-06-20");
        write(supervisor, BATCH, batch(OTHER_GROUP, outside), 404);
        write(supervisor, BATCH, batch(GROUP, outside), 404);
        write(hq, BATCH, batch(FOREIGN_GROUP, north), 404);
        write(hq, BATCH, batch(OTHER_GROUP, north), 404);
        write(manager, BATCH, batch(GROUP, north), 403);
        write(supervisor, PLANS, north, 403);
        write(supervisor, TEMPLATES, Map.of("title", title, "items", List.of(item("禁止维护模板"))), 403);
        update(supervisor, PLANNING + "/stores/" + NORTH + "/exemptions/2026-06-21", Map.of("kind", "EXEMPT"), 403);
        update(supervisor, BATCH_VERSION, versions(template, 1, expected(outsidePlan, 1, "2026-06-20")), 404);
        mvc.perform(get(PLANNING).session(manager.session())).andExpect(status().isForbidden());

        Map<String, Object> spot = new HashMap<>(north);
        spot.put("inspectionType", "SPOT");
        write(hq, PLANS, spot, 400);
        write(supervisor, BATCH, batch(GROUP, spot), 400);
        Map<String, Object> opening = new HashMap<>(plan(template, WEST, WEST_SHIFT, "2026-06-19"));
        opening.put("inspectionType", "OPENING");
        write(supervisor, BATCH, batch(GROUP, north, opening), 400);
        write(supervisor, BATCH, batch(GROUP, north, north), 400);
        assertThat(count("SELECT count(*) FROM closing_plans WHERE template_id = ?", template)).isOne();
    }

    @Test
    void updatesAllStoresOrNoneAndPreservesVersionSnapshotsAcrossLocalDates() throws Exception {
        clock.at.set(Instant.parse("2026-07-06T04:00:00Z"));
        Client hq = login("hq");
        Client supervisor = login("batch.supervisor");
        String title = "批量发布与换版验收";
        String template = createTemplate(hq, title);
        Map<String, Object> north = plan(template, NORTH, NORTH_SHIFT, MONDAY);
        Map<String, Object> west = plan(template, WEST, WEST_SHIFT, SUNDAY);
        // 末店使用了其他门店班次，首店已即时生成的检查也必须回滚。
        write(supervisor, BATCH, batch(GROUP, north, plan(template, WEST, NORTH_SHIFT, SUNDAY)), 404);
        assertThat(count("SELECT count(*) FROM closing_plans WHERE template_id = ?", template)).isZero();
        assertThat(count("SELECT count(*) FROM inspections WHERE title = ?", title)).isZero();

        JsonNode created = write(supervisor, BATCH, batch(GROUP, north, west), 200).path("plans");
        assertThat(texts(created, "storeId")).containsExactly(NORTH, WEST);
        assertThat(texts(created, "effectiveOn")).containsExactly(MONDAY, SUNDAY);
        String northPlan = created.get(0).path("planId").asText();
        String westPlan = created.get(1).path("planId").asText();
        assertSnapshots(template, WEST + ":" + SUNDAY + ":旧版本内容", NORTH + ":" + MONDAY + ":旧版本内容");
        write(supervisor, BATCH, batch(GROUP, north, west), 409);
        assertThat(count("SELECT count(*) FROM closing_plans WHERE template_id = ?", template)).isEqualTo(2);
        update(supervisor, PLANS + "/" + northPlan + "/version", Map.of("templateVersion", 1), 403);
        write(supervisor, PLANS + "/" + northPlan + "/stop", Map.of(), 403);

        revise(hq, template, title, "第二版内容", 1);
        Map<String, Object> northV1 = expected(northPlan, 1, MONDAY);
        Map<String, Object> westV1 = expected(westPlan, 1, SUNDAY);
        update(supervisor, BATCH_VERSION, versions(template, 2, northV1, expected(westPlan, 1, MONDAY)), 409);
        assertThat(count("SELECT count(*) FROM closing_plan_revisions WHERE plan_id = ?", northPlan)).isOne();
        Map<String, Object> switchToSecond = versions(template, 2, northV1, westV1);
        JsonNode switched = update(supervisor, BATCH_VERSION, switchToSecond, 200).path("plans");
        assertThat(texts(switched, "effectiveOn")).containsExactly(TUESDAY, MONDAY);

        clock.at.set(Instant.parse("2026-07-06T22:00:00Z"));
        generation.generate();
        assertThat(update(supervisor, BATCH_VERSION, switchToSecond, 200).path("plans")).isEqualTo(switched);
        assertThat(count("SELECT count(*) FROM closing_plan_revisions WHERE plan_id = ?", westPlan)).isEqualTo(2);
        assertSnapshots(template, WEST + ":" + SUNDAY + ":旧版本内容", WEST + ":" + MONDAY + ":第二版内容",
            NORTH + ":" + MONDAY + ":旧版本内容", NORTH + ":" + TUESDAY + ":第二版内容");

        revise(hq, template, title, "第三版内容", 2);
        update(supervisor, BATCH_VERSION, versions(template, 3, northV1, westV1), 409);
        try {
            // 北街退回表面营业日后，已计算的周二仍必须保留第二版。
            setNorthCutoff(hq, "08:00");
            JsonNode third = update(supervisor, BATCH_VERSION,
                versions(template, 3, expected(northPlan, 2, TUESDAY), expected(westPlan, 2, MONDAY)), 200).path("plans");
            assertThat(texts(third, "effectiveOn")).containsExactly("2026-07-08", TUESDAY);
        } finally {
            setNorthCutoff(hq, "06:00");
        }
        clock.at.set(Instant.parse("2026-07-07T22:00:00Z"));
        generation.generate();
        assertSnapshots(template, WEST + ":" + SUNDAY + ":旧版本内容", WEST + ":" + MONDAY + ":第二版内容",
            NORTH + ":" + MONDAY + ":旧版本内容", WEST + ":" + TUESDAY + ":第三版内容",
            NORTH + ":" + TUESDAY + ":第二版内容", NORTH + ":2026-07-08:第三版内容");
    }

    private String createTemplate(Client hq, String title) throws Exception {
        write(hq, TEMPLATES, Map.of("title", title, "items", List.of(item("旧版本内容"))), 204);
        return read(hq, PLANNING).path("templates").valueStream()
            .filter(row -> row.path("title").asText().equals(title)).findFirst().orElseThrow().path("id").asText();
    }

    private void revise(Client hq, String template, String title, String itemTitle, int expected) throws Exception {
        update(hq, TEMPLATES + "/" + template, Map.of("title", title, "items", List.of(item(itemTitle)), "expectedVersion", expected), 204);
    }

    private static Map<String, Object> item(String title) {
        return Map.of("title", title, "area", "后厨", "createsIssue", false, "requiresPhotoOnFailure", false);
    }

    private static Map<String, Object> plan(String template, String store, String shift, String date) {
        return Map.of("templateId", template, "templateVersion", 1, "storeId", store, "shiftId", shift, "startsOn", date);
    }

    @SafeVarargs
    private static Map<String, Object> batch(String group, Map<String, Object>... plans) {
        return Map.of("groupId", group, "plans", List.of(plans));
    }

    private static Map<String, Object> expected(String id, int version, String date) {
        return Map.of("planId", id, "expectedVersion", version, "expectedRevisionStartsOn", date);
    }

    @SafeVarargs
    private static Map<String, Object> versions(String template, int version, Map<String, Object>... targets) {
        return Map.of("groupId", GROUP, "templateId", template, "templateVersion", version, "targets", List.of(targets));
    }

    private void setNorthCutoff(Client hq, String cutoff) throws Exception {
        update(hq, "/api/admin/stores/" + NORTH, Map.of("name", "北街店", "zoneId", "Asia/Shanghai", "businessDayStart", cutoff), 204);
    }

    private JsonNode update(Client client, String endpoint, Map<String, ?> payload, int expected) throws Exception {
        return json.readTree(mvc.perform(put(endpoint).session(client.session()).header(client.header(), client.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload)))
            .andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray());
    }

    private void assertSnapshots(String template, String... expected) {
        assertThat(jdbc.queryForList("""
            SELECT i.store_id || ':' || i.business_date::text || ':' || x.title
            FROM closing_plans p JOIN inspections i ON i.plan_id = p.id
            JOIN inspection_items x ON x.inspection_id = i.id WHERE p.template_id = ?
            """, String.class, template)).containsExactlyInAnyOrder(expected);
    }

    private int count(String sql, String value) {
        return jdbc.queryForObject(sql, Integer.class, value);
    }

    private static List<String> texts(JsonNode rows, String field) {
        return rows.valueStream().map(row -> row.path(field).asText()).toList();
    }
}
