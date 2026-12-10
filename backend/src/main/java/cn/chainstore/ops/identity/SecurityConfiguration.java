package cn.chainstore.ops.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN;
import static jakarta.servlet.http.HttpServletResponse.SC_NO_CONTENT;
import static jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfiguration {
    private static final String SESSION_PATH = "/api/session";
    private static final PathPatternRequestMatcher.Builder PATH = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher LOGIN = PATH.matcher(HttpMethod.POST, SESSION_PATH);
    private static final RequestMatcher LOGOUT = PATH.matcher(HttpMethod.DELETE, SESSION_PATH);
    private static final List<RequestMatcher> PASSWORD_SETUP_PATHS = List.of(LOGOUT,
            PATH.matcher(HttpMethod.GET, SESSION_PATH), PATH.matcher(HttpMethod.GET, "/api/csrf"),
            PATH.matcher(HttpMethod.POST, SESSION_PATH + "/password"));

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, IdentityMapper mapper) throws Exception {
        return http
                .addFilterAfter(new CurrentAccountFilter(mapper), SecurityContextHolderFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/csrf", "/actuator/health").permitAll()
                        .requestMatchers(LOGIN).permitAll()
                        .anyRequest().authenticated())
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                error(response, SC_UNAUTHORIZED, "请先登录"))
                        .accessDeniedHandler((request, response, exception) -> {
                            // CSRF 先于授权检查，已过期的业务请求仍需要引导用户重新登录。
                            if (!LOGIN.matches(request) && SecurityContextHolder.getContext().getAuthentication() == null) {
                                error(response, SC_UNAUTHORIZED, "请先登录");
                                return;
                            }
                            error(response, SC_FORBIDDEN, "操作未获授权或安全校验失败");
                        }))
                .formLogin(form -> form.loginPage(SESSION_PATH).loginProcessingUrl(SESSION_PATH)
                        .successHandler((request, response, authentication) -> response.setStatus(SC_NO_CONTENT))
                        .failureHandler((request, response, exception) ->
                                error(response, SC_UNAUTHORIZED, "账号或密码错误")))
                .logout(logout -> logout
                        .logoutRequestMatcher(LOGOUT)
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(SC_NO_CONTENT))
                        .deleteCookies("JSESSIONID"))
                .build();
    }

    @Bean
    UserDetailsService userDetailsService(IdentityMapper mapper) {
        return username -> {
            IdentityMapper.Credentials row = mapper.findCredentials(username);
            if (row == null) {
                throw new UsernameNotFoundException("账号不存在");
            }
            return new SessionPrincipal(row.account(), row.passwordHash());
        };
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    private static void error(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    private static final class CurrentAccountFilter extends OncePerRequestFilter {
        private final IdentityMapper mapper;
        private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

        CurrentAccountFilter(IdentityMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof SessionPrincipal principal) {
                Account actor = principal.getAccount();
                if (!actor.enabled() || !actor.equals(mapper.findAccount(actor.id()))) {
                    logout.logout(request, response, authentication);
                    error(response, SC_UNAUTHORIZED, "账号已变更，请重新登录");
                    return;
                }
                if (actor.mustChangePassword() && PASSWORD_SETUP_PATHS.stream().noneMatch(path -> path.matches(request))) {
                    error(response, SC_FORBIDDEN, "请先修改初始密码");
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    public static final class SessionPrincipal extends User {
        private final Account account;

        SessionPrincipal(Account account, String passwordHash) {
            super(account.username(), passwordHash, account.enabled(), true, true, true,
                    List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
            this.account = account;
        }

        public Account getAccount() {
            return account;
        }
    }
}
