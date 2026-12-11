package cn.chainstore.ops.notification;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import cn.chainstore.ops.notification.WebhookSender.Message;
import cn.chainstore.ops.notification.WebhookSender.Result;
import cn.chainstore.ops.notification.WebhookSettings.Provider;
import cn.chainstore.ops.notification.WebhookSettings.Target;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WebhookSenderTest {
    private static final String TEST_SECRET = "test-secret";
    private static final Instant AT = Instant.ofEpochSecond(1_700_000_000);
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.parse("2026-02-01T00:00:00Z");
    private static final OffsetDateTime DUE_AT = OffsetDateTime.parse("2026-01-31T23:59:00Z");
    private static final Message MESSAGE = new Message("delivery-1", NoticeKind.ISSUE_OVERDUE,
        "issue-1", "YC-0042", "北街店", OCCURRED_AT, DUE_AT);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final WebhookSender sender = new WebhookSender();
    private final AtomicReference<Reply> reply = new AtomicReference<>();
    private final BlockingQueue<Received> received = new LinkedBlockingQueue<>();
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;

    @BeforeEach
    void startReceiver() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(handlers);
        server.createContext("/", this::receive);
        server.start();
    }

    @AfterEach
    void stopReceiver() {
        if (server != null) {
            server.stop(0);
        }
        handlers.shutdownNow();
    }

    @Test
    void signsExactGenericJsonAndKeepsDeliveryStableOnRetry() throws InterruptedException {
        Target target = target(Provider.WEBHOOK, "/hook", TEST_SECRET);
        reply.set(new Reply(503, "服务暂不可用", null));
        assertThat(sender.send(target, MESSAGE, AT)).isEqualTo(new Result(false, true, "HTTP_503"));
        Received first = request();
        assertThat(first.method()).isEqualTo("POST");
        assertThat(first.headers().getFirst("Content-Type")).isEqualTo("application/json; charset=UTF-8");
        assertThat(first.headers().getFirst("X-Chainstore-Delivery-Id")).isEqualTo("delivery-1");
        assertThat(first.headers().getFirst("X-Chainstore-Timestamp")).isEqualTo("1700000000");
        assertThat(first.headers().getFirst("X-Chainstore-Signature"))
            .isEqualTo("sha256=a7166f1e81e7a43fef8ecdcabce8ee3e4a2eeaa0cf1390d3388fe81c86f80371");
        assertThat(new String(first.body(), UTF_8)).isEqualTo("""
            {"deliveryId":"delivery-1","kind":"ISSUE_OVERDUE","issueId":"issue-1","issueCode":"YC-0042","storeName":"北街店","occurredAt":"2026-02-01T00:00:00Z","dueAt":"2026-01-31T23:59:00Z"}
            """.strip());

        reply.set(new Reply(204, "", null));
        assertThat(sender.send(target, MESSAGE, AT.plusSeconds(1))).isEqualTo(new Result(true, false, null));
        Received second = request();
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.headers().getFirst("X-Chainstore-Delivery-Id")).isEqualTo("delivery-1");
        assertThat(second.headers().getFirst("X-Chainstore-Signature"))
            .isEqualTo("sha256=91b60f5cdc8413616538536538db29d0788b7ee63f131d9a466f1db62321f97f");
    }

    @Test
    void sendsThreeRobotFormatsAndUsesProviderSignatures() throws InterruptedException {
        reply.set(new Reply(200, """
            {"errcode":0,"errmsg":"ok"}
            """, null));
        assertThat(sender.send(target(Provider.WEWORK, "/hook?key=fake", ""), MESSAGE, AT).delivered()).isTrue();
        Received wework = request();
        JsonNode weworkBody = JSON.readTree(wework.body());
        assertThat(wework.uri().getRawQuery()).isEqualTo("key=fake");
        assertThat(weworkBody.path("msgtype").asString()).isEqualTo("text");
        assertThat(weworkBody.at("/text/content").asString()).contains("巡班", "北街店", "YC-0042", "delivery-1");

        assertThat(sender.send(target(Provider.DINGTALK, "/hook?access_token=fake%2Btoken", TEST_SECRET), MESSAGE, AT)
            .delivered()).isTrue();
        Received dingtalk = request();
        assertThat(dingtalk.uri().getRawQuery()).isEqualTo("access_token=fake%2Btoken&timestamp=1700000000000"
            + "&sign=BYMqUCZnSqbfPf1GCfZftO7Rg2g6P%2BRp3%2F4%2BbLNtSGA%3D");
        assertThat(JSON.readTree(dingtalk.body())).isEqualTo(weworkBody);

        reply.set(new Reply(200, """
            {"code":0,"msg":"success","StatusCode":0}
            """, null));
        Message untrustedStoreName = new Message("delivery-1", NoticeKind.ISSUE_ESCALATED, "issue-1", "YC-0042",
            "北街店\n<at user_id=\"all\">", OCCURRED_AT, DUE_AT);
        assertThat(sender.send(target(Provider.FEISHU, "/hook", "demo"), untrustedStoreName,
            Instant.ofEpochSecond(1_599_360_473)).delivered()).isTrue();
        JsonNode feishu = JSON.readTree(request().body());
        assertThat(feishu.path("msg_type").asString()).isEqualTo("text");
        assertThat(feishu.path("timestamp").asString()).isEqualTo("1599360473");
        assertThat(feishu.path("sign").asString()).isEqualTo("l1N0gAcBjdwBvGm1xMjOF0XSyaLRpR7tuO5dHfhAYc8=");
        assertThat(feishu.at("/content/text").asString()).contains("异常超时升级", "北街店 ＜at")
            .doesNotContain("<at");
    }

    @Test
    void distinguishesPermanentErrorsFromRetriesAndRejectsRedirects() throws InterruptedException {
        Target robot = target(Provider.FEISHU, "/hook", "demo");
        reply.set(new Reply(200, """
            {"code":19021,"StatusCode":0,"msg":"外部响应可能含凭据"}
            """, null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "REMOTE_REJECTED"));
        reply.set(new Reply(200, """
            {"StatusCode":0}
            """, null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "INVALID_RESPONSE"));
        reply.set(new Reply(200, """
            {"code":"0"}
            """, null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "INVALID_RESPONSE"));
        reply.set(new Reply(200, "", null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "INVALID_RESPONSE"));
        reply.set(new Reply(429, "x".repeat(17 * 1024), null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, true, "HTTP_429"));
        reply.set(new Reply(200, "x".repeat(17 * 1024), null));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "RESPONSE_TOO_LARGE"));

        received.clear();
        reply.set(new Reply(302, "", "/other"));
        assertThat(sender.send(robot, MESSAGE, AT)).isEqualTo(new Result(false, false, "HTTP_302"));
        assertThat(request().uri().getPath()).isEqualTo("/hook");
        assertThat(received).isEmpty();
    }

    @Test
    void retriesProviderRateLimitsReportedWithHttpSuccess() {
        Map<Provider, String> rateLimits = Map.of(Provider.WEWORK, "{\"errcode\":45009}",
            Provider.DINGTALK, "{\"errcode\":130101}", Provider.FEISHU, "{\"code\":11232}");
        rateLimits.forEach((provider, body) -> {
            reply.set(new Reply(200, body, null));
            assertThat(sender.send(target(provider, "/hook", TEST_SECRET), MESSAGE, AT))
                .as("%s 限流", provider).isEqualTo(new Result(false, true, "REMOTE_RATE_LIMIT"));
        });
        reply.set(new Reply(200, "{\"errcode\":11232}", null));
        assertThat(sender.send(target(Provider.DINGTALK, "/hook", TEST_SECRET), MESSAGE, AT))
            .isEqualTo(new Result(false, false, "REMOTE_REJECTED"));
    }

    @Test
    void timesOutWhileReadingRobotBody() {
        CountDownLatch finish = new CountDownLatch(1);
        server.createContext("/slow", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, 0);
                OutputStream body = exchange.getResponseBody();
                body.write('{');
                body.flush();
                finish.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTimeout(Duration.ofSeconds(8), () -> assertThat(sender.send(
                target(Provider.WEWORK, "/slow", ""), MESSAGE, AT)).isEqualTo(new Result(false, true, "TIMEOUT")));
        } finally {
            finish.countDown();
        }
    }

    private void receive(HttpExchange exchange) throws IOException {
        try (exchange) {
            received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI(), exchange.getRequestHeaders(),
                exchange.getRequestBody().readAllBytes()));
            Reply current = reply.get();
            if (current.location() != null) {
                exchange.getResponseHeaders().set("Location", current.location());
            }
            byte[] body = current.body().getBytes(UTF_8);
            exchange.sendResponseHeaders(current.status(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
        }
    }

    private Received request() throws InterruptedException {
        Received request = received.poll(1, TimeUnit.SECONDS);
        assertThat(request).isNotNull();
        return request;
    }

    private Target target(Provider provider, String path, String secret) {
        return new Target("fixture", provider, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path),
            secret, "org-1", "north-street", Set.of(NoticeKind.ISSUE_OVERDUE, NoticeKind.ISSUE_ESCALATED));
    }

    private record Reply(int status, String body, String location) {}
    private record Received(String method, URI uri, Headers headers, byte[] body) {}
}
