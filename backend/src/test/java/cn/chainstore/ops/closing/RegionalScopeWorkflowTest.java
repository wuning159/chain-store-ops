package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class RegionalScopeWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "regional_scope_" + UUID.randomUUID().toString().replace("-", "");
    private static final String GROUPS = "/api/admin/store-groups";
    private static final String NORTH = "north-street";
    private static final String EAST = "east-street";
    private static final String UNASSIGNED = "unassigned";
    private static final String FOREIGN = "outside-organization";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('outside-org', '另一个组织');
            INSERT INTO stores VALUES
                ('east-street', 'org-demo', '东街门店', 'Asia/Shanghai', '06:00'),
                ('unassigned', 'org-demo', '未归组门店', 'Asia/Shanghai', '06:00'),
                ('outside-organization', 'outside-org', '另一组织门店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_groups VALUES ('foreign-region', 'outside-org', '组织外片区');
            INSERT INTO store_group_members VALUES ('outside-organization', 'foreign-region', 'outside-org');
            """);
    }

    @AfterAll
    static void clean(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void usesCurrentGroupMembershipAndRevokesSessionsWhenTheSupervisorIsReassigned() throws Exception {
        Client hq = login("hq");
        write(hq, GROUPS, Map.of("name", "北片", "storeIds", List.of(NORTH)), 204);
        write(hq, GROUPS, Map.of("name", "东片", "storeIds", List.of(EAST)), 204);
        write(hq, GROUPS, Map.of("name", "非法片区", "storeIds", List.of(FOREIGN)), 404);
        write(hq, GROUPS, Map.of("name", "重叠片区", "storeIds", List.of(NORTH)), 409);
        write(hq, GROUPS, Map.of("name", "同批重复", "storeIds", List.of(EAST, EAST)), 400);
        update(hq, GROUPS + "/foreign-region", Map.of("name", "篡改片区", "storeIds", List.of()), 404);
        write(hq, "/api/admin/users", Map.of("username", "foreign.supervisor", "displayName", "越权督导",
            "role", "SUPERVISOR", "groupId", "foreign-region", "shiftIds", List.of(), "password", PASSWORD), 404);

        JsonNode overview = read(hq, "/api/admin");
        String northGroup = groupId(overview, "北片");
        String eastGroup = groupId(overview, "东片");
        write(hq, "/api/admin/users", Map.of("username", "north.supervisor", "displayName", "北片督导",
            "role", "SUPERVISOR", "groupId", northGroup, "shiftIds", List.of(), "password", PASSWORD), 204);
        String supervisorId = read(hq, "/api/admin").path("users").valueStream()
            .filter(user -> "north.supervisor".equals(user.path("username").asText())).findFirst().orElseThrow()
            .path("id").asText();
        Client firstLogin = login("north.supervisor");
        String newPassword = UUID.randomUUID().toString();
        write(firstLogin, "/api/session/password", Map.of("currentPassword", PASSWORD, "newPassword", newPassword), 204);
        Client supervisor = login("north.supervisor", newPassword);
        assertThat(read(supervisor, "/api/session").path("role").asText()).isEqualTo("SUPERVISOR");
        assertStores(supervisor, NORTH);
        assertStores(hq, NORTH, EAST, UNASSIGNED);
        assertStores(login("manager"), NORTH);
        assertStores(login("night"), NORTH);
        mvc.perform(get("/api/admin").session(supervisor.session())).andExpect(status().isForbidden());
        mvc.perform(get("/api/issue-archive").session(supervisor.session())).andExpect(status().isForbidden());
        mvc.perform(get("/api/reports/weekly").session(supervisor.session())).andExpect(status().isForbidden());
        write(supervisor, GROUPS, Map.of("name", "越权新增", "storeIds", List.of()), 403);

        Client employee = login("night");
        JsonNode report = write(employee, "/api/issues/reports", Map.of("requestId", UUID.randomUUID().toString(),
            "title", "片区发现", "area", "后厨", "note", "核对权限", "accountId", "night", "shiftId", "night-shift"), 200);
        String issue = "/api/issues/" + report.path("id").asText();
        assertThat(read(supervisor, issue).path("id").asText()).isEqualTo(report.path("id").asText());
        write(supervisor, issue + "/attempts", Map.of("note", "越权提交", "attachmentId", "missing"), 403);
        String inspect = read(hq, "/api/workspace").path("inspections").get(0).path("id").asText();
        String photo = attachment("night");
        jdbc.update("UPDATE attachments SET claimed_at = now() WHERE id = ?", photo);

        update(hq, GROUPS + "/" + northGroup, Map.of("name", "北片", "storeIds", List.of()), 204);
        update(hq, GROUPS + "/" + eastGroup, Map.of("name", "东片", "storeIds", List.of(NORTH, EAST)), 204);
        assertStores(supervisor);
        mvc.perform(get(issue).session(supervisor.session())).andExpect(status().isNotFound());
        mvc.perform(get("/api/inspections/" + inspect).session(supervisor.session())).andExpect(status().isNotFound());
        mvc.perform(get("/api/attachments/" + photo + "/content").session(supervisor.session())).andExpect(status().isNotFound());

        update(hq, "/api/admin/users/" + supervisorId, Map.of("displayName", "北片督导", "role", "SUPERVISOR",
            "groupId", eastGroup, "shiftIds", List.of(), "enabled", true, "canManage", false), 204);
        mvc.perform(get("/api/workspace").session(supervisor.session())).andExpect(status().isUnauthorized());
        assertStores(login("north.supervisor", newPassword), NORTH, EAST);
    }

    private void assertStores(Client client, String... ids) throws Exception {
        assertThat(read(client, "/api/workspace").path("stores").valueStream().map(store -> store.path("id").asText()))
            .containsExactlyInAnyOrder(ids);
    }

    private static String groupId(JsonNode overview, String name) {
        return overview.path("groups").valueStream().filter(group -> name.equals(group.path("name").asText()))
            .findFirst().orElseThrow().path("id").asText();
    }

    private void update(Client client, String path, Map<String, ?> payload, int expected) throws Exception {
        mvc.perform(put(path).session(client.session()).header(client.header(), client.token())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload)))
            .andExpect(status().is(expected));
    }
}
