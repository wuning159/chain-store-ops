package cn.chainstore.ops.closing;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("demo")
@Import(WorkflowTestSupport.TestTime.class)
abstract class WorkflowTestSupport {
    static final String PASSWORD = UUID.randomUUID().toString();
    static final Instant NIGHT = Instant.parse("2026-06-10T15:55:00Z");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired TestClock clock;
    final JsonMapper json = JsonMapper.builder().build();

    static void configureSchema(DynamicPropertyRegistry properties, String schema) {
        properties.add("spring.datasource.url", () -> {
            String url = System.getenv("CHAINSTORE_TEST_DB_URL");
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        });
        properties.add("spring.datasource.username", () -> System.getenv("CHAINSTORE_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("CHAINSTORE_TEST_DB_PASSWORD"));
        properties.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        properties.add("spring.flyway.default-schema", () -> schema);
        properties.add("CHAINSTORE_DEMO_PASSWORD", () -> PASSWORD);
    }

    // 业务集成测试用真实附件元数据执行绑定，真实 S3 字节读写可单独验证。
    String attachment(String uploader) {
        return attachment(uploader, "north-street");
    }

    String attachment(String uploader, String storeId) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
            INSERT INTO attachments (id, store_id, uploader_id, object_key, file_name, content_type, byte_size)
            VALUES (?, ?, ?, ?, '证据.png', 'image/png', 64)
            """, id, storeId, uploader, "photos/" + id);
        return id;
    }

    Client login(String username) throws Exception {
        return login(username, PASSWORD);
    }

    Client login(String username, String password) throws Exception {
        MvcResult csrf = mvc.perform(get("/api/csrf")).andExpect(status().isOk()).andReturn();
        MockHttpSession anonymous = (MockHttpSession) csrf.getRequest().getSession(false);
        JsonNode token = body(csrf);
        MvcResult loggedIn = mvc.perform(post("/api/session").session(anonymous).contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .param("username", username).param("password", password)
            .header(token.path("headerName").asText(), token.path("token").asText()))
            .andExpect(status().isNoContent()).andReturn();
        MockHttpSession session = (MockHttpSession) loggedIn.getRequest().getSession(false);
        JsonNode fresh = body(mvc.perform(get("/api/csrf").session(session)).andExpect(status().isOk()).andReturn());
        return new Client(username, session, fresh.path("headerName").asText(), fresh.path("token").asText());
    }

    JsonNode read(Client client, String path) throws Exception {
        return body(mvc.perform(get(path).session(client.session())).andExpect(status().isOk()).andReturn());
    }

    JsonNode write(Client client, String path, Map<String, ?> payload, int expected) throws Exception {
        return body(mvc.perform(client.post(path).content(json.writeValueAsBytes(payload)))
            .andExpect(status().is(expected)).andReturn());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    record Client(String username, MockHttpSession session, String header, String token) {
        MockHttpServletRequestBuilder post(String path) {
            return MockMvcRequestBuilders.post(path)
                .session(session).header(header, token).contentType(MediaType.APPLICATION_JSON);
        }
    }

    @TestConfiguration
    static class TestTime {
        @Bean @Primary TestClock testClock() {
            return new TestClock();
        }
    }

    static final class TestClock extends Clock {
        final AtomicReference<Instant> at = new AtomicReference<>(NIGHT);

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return at.get(); }
    }
}
