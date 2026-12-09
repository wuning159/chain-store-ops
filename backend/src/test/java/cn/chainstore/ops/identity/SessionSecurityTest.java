package cn.chainstore.ops.identity;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SessionController.class)
@Import(SecurityConfiguration.class)
class SessionSecurityTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockitoBean
    IdentityMapper mapper;

    @Test
    void loginAndLogoutUseSessionAndFreshCsrfToken() throws Exception {
        String password = UUID.randomUUID().toString();
        when(mapper.findCredentials("night")).thenReturn(new IdentityMapper.Credentials(
                "night", "org", "north-street", "night", "夜班店员", Role.STAFF, passwordEncoder.encode(password)));

        MvcResult csrf = mvc.perform(get("/api/csrf")).andExpect(status().isOk()).andReturn();
        MockHttpSession session = (MockHttpSession) csrf.getRequest().getSession(false);
        String previousSessionId = session.getId();
        MvcResult login = mvc.perform(post("/api/session").session(session)
                        .with(request -> {
                            // 模拟 Servlet 容器从浏览器 Cookie 解析出的会话 ID。
                            request.setRequestedSessionId(previousSessionId);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "night").param("password", password)
                        .header(csrfValue(csrf, "$.headerName"), csrfValue(csrf, "$.token")))
                .andExpect(status().isNoContent()).andReturn();
        MockHttpSession authenticated = (MockHttpSession) login.getRequest().getSession(false);
        assertNotEquals(previousSessionId, authenticated.getId());

        mvc.perform(get("/api/session").session(authenticated))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("night"))
                .andExpect(jsonPath("$.role").value("STAFF"))
                .andExpect(jsonPath("$.organizationId").doesNotExist());
        mvc.perform(delete("/api/session").session(authenticated)
                        .header(csrfValue(csrf, "$.headerName"), csrfValue(csrf, "$.token")))
                .andExpect(status().isForbidden());

        MvcResult fresh = mvc.perform(get("/api/csrf").session(authenticated)).andExpect(status().isOk()).andReturn();
        mvc.perform(delete("/api/session").session(authenticated)
                        .header(csrfValue(fresh, "$.headerName"), csrfValue(fresh, "$.token")))
                .andExpect(status().isNoContent());
        assertTrue(authenticated.isInvalid());
    }

    @Test
    void invalidSessionAndInvalidCsrfHaveDifferentStatus() throws Exception {
        mvc.perform(get("/api/session")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/issues/example/attempts")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/session")).andExpect(status().isForbidden());
    }

    private static String csrfValue(MvcResult response, String path) throws Exception {
        return JsonPath.read(response.getResponse().getContentAsString(), path);
    }
}
