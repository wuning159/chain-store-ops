package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.WebhookSettings.Provider.WEBHOOK;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME;

import cn.chainstore.ops.notification.WebhookSettings.Provider;
import cn.chainstore.ops.notification.WebhookSettings.Target;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class WebhookSender {
    private static final String SIGN_ALGORITHM = "HmacSHA256";
    private static final String DELIVERY_ID = "X-Chainstore-Delivery-Id";
    private static final String TIMESTAMP = "X-Chainstore-Timestamp";
    private static final String SIGNATURE = "X-Chainstore-Signature";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final int MAX_RESPONSE_BYTES = 16 * 1024;
    private static final int WEWORK_RATE_LIMIT = 45009;
    private static final int DINGTALK_RATE_LIMIT = 130101;
    private static final int FEISHU_RATE_LIMIT = 11232;
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .build();

    private final HttpClient http;

    WebhookSender() {
        http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    record Message(String deliveryId, NoticeKind kind, String issueId, String issueCode, String storeName,
                   OffsetDateTime occurredAt, OffsetDateTime dueAt) {}

    record Result(boolean delivered, boolean retryable, String error) {}

    Result send(Target target, Message message, Instant at) {
        HttpRequest request = request(target, message, at);
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request,
            info -> new LimitedBody(target.provider() != WEBHOOK && successfulHttp(info.statusCode())));
        try {
            // 截止时间包含读取正文，防止通知接收端占用发送线程等候慢响应。
            HttpResponse<byte[]> response = exchange.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            if (!successfulHttp(status)) {
                boolean retryable = status == 408 || status == 429 || (status >= 500 && status < 600);
                return new Result(false, retryable, "HTTP_" + status);
            }
            return target.provider() == WEBHOOK ? new Result(true, false, null)
                : robotResult(target.provider(), response.body());
        } catch (TimeoutException error) {
            exchange.cancel(true);
            return new Result(false, true, "TIMEOUT");
        } catch (InterruptedException error) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            return new Result(false, true, "INTERRUPTED");
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            if (cause instanceof ResponseTooLarge) {
                return new Result(false, false, "RESPONSE_TOO_LARGE");
            }
            return new Result(false, true, cause instanceof HttpTimeoutException ? "TIMEOUT" : "NETWORK");
        }
    }

    private static HttpRequest request(Target target, Message message, Instant at) {
        HttpRequest.Builder request = HttpRequest.newBuilder().timeout(REQUEST_TIMEOUT)
            .header("Content-Type", "application/json; charset=UTF-8");
        URI url = target.url();
        String text = target.provider() == WEBHOOK ? "" : robotText(message);
        byte[] body;
        switch (target.provider()) {
            case WEBHOOK -> {
                body = genericBody(message);
                String timestamp = Long.toString(at.getEpochSecond());
                Mac mac = hmac(target.secret());
                mac.update((timestamp + "\n").getBytes(UTF_8));
                request.header(DELIVERY_ID, message.deliveryId()).header(TIMESTAMP, timestamp)
                    .header(SIGNATURE, "sha256=" + HexFormat.of().formatHex(mac.doFinal(body)));
            }
            case WEWORK -> body = standardRobotBody(text);
            case DINGTALK -> {
                String timestamp = Long.toString(at.toEpochMilli());
                byte[] input = (timestamp + "\n" + target.secret()).getBytes(UTF_8);
                String signature = Base64.getEncoder().encodeToString(hmac(target.secret()).doFinal(input));
                String separator = url.getRawQuery() == null ? "?" : "&";
                url = URI.create(url.toASCIIString() + separator + "timestamp=" + timestamp
                    + "&sign=" + URLEncoder.encode(signature, UTF_8));
                body = standardRobotBody(text);
            }
            case FEISHU -> {
                String timestamp = Long.toString(at.getEpochSecond());
                // 飞书取时间戳和密钥拼成 HMAC 密钥，签名的数据为空。
                String signature = Base64.getEncoder().encodeToString(hmac(timestamp + "\n" + target.secret()).doFinal());
                body = JSON.writeValueAsBytes(Map.of("timestamp", timestamp, "sign", signature,
                    "msg_type", "text", "content", Map.of("text", text)));
            }
            default -> throw new IllegalStateException("未支持的 Webhook 渠道");
        }
        return request.uri(url).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
    }

    private static byte[] genericBody(Message message) {
        // 固定字段顺序，确保同一投递在其他实例重试时使用相同的原始请求体。
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("deliveryId", message.deliveryId());
        payload.put("kind", message.kind().name());
        payload.put("issueId", message.issueId());
        payload.put("issueCode", message.issueCode());
        payload.put("storeName", message.storeName());
        payload.put("occurredAt", message.occurredAt().format(ISO_OFFSET_DATE_TIME));
        payload.put("dueAt", message.dueAt().format(ISO_OFFSET_DATE_TIME));
        return JSON.writeValueAsBytes(payload);
    }

    private static byte[] standardRobotBody(String text) {
        return JSON.writeValueAsBytes(Map.of("msgtype", "text", "text", Map.of("content", text)));
    }

    private static String robotText(Message message) {
        String event = switch (message.kind()) {
            case HANDOVER_REQUESTED -> "异常待接手";
            case REVIEW_REQUESTED -> "整改待复核";
            case FIX_RETURNED -> "整改退回补改";
            case ISSUE_OVERDUE -> "异常处理超时";
            case ISSUE_ESCALATED -> "异常超时升级";
            default -> throw new IllegalArgumentException("该事件不支持外部通知");
        };
        // 门店名称由用户录入，避免被群机器人解释为提及成员的标记。
        String store = message.storeName().replace('<', '＜').replace('>', '＞').replace('\r', ' ').replace('\n', ' ');
        return "巡班 · " + event + "\n门店 " + store + "\n异常 " + message.issueCode()
            + "\n发生时间 " + message.occurredAt().format(ISO_OFFSET_DATE_TIME)
            + "\n处理截止 " + message.dueAt().format(ISO_OFFSET_DATE_TIME) + "\n投递 " + message.deliveryId();
    }

    private static Mac hmac(String key) {
        try {
            Mac mac = Mac.getInstance(SIGN_ALGORITHM);
            mac.init(new SecretKeySpec(key.getBytes(UTF_8), SIGN_ALGORITHM));
            return mac;
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("无法生成 Webhook 签名", error);
        }
    }

    private static boolean successfulHttp(int status) {
        return status >= 200 && status < 300;
    }

    private static Result robotResult(Provider provider, byte[] body) {
        try {
            JsonNode code = JSON.readTree(body).path(provider == Provider.FEISHU ? "code" : "errcode");
            if (!code.isIntegralNumber() || !code.canConvertToInt()) {
                return new Result(false, false, "INVALID_RESPONSE");
            }
            int businessCode = code.intValue();
            if (businessCode == 0) {
                return new Result(true, false, null);
            }
            // 群机器人可能用 HTTP 200 表示限流，按对应平台的业务码进入退避重试。
            boolean rateLimited = switch (provider) {
                case WEWORK -> businessCode == WEWORK_RATE_LIMIT;
                case DINGTALK -> businessCode == DINGTALK_RATE_LIMIT;
                case FEISHU -> businessCode == FEISHU_RATE_LIMIT;
                case WEBHOOK -> false;
            };
            return new Result(false, rateLimited, rateLimited ? "REMOTE_RATE_LIMIT" : "REMOTE_REJECTED");
        } catch (JacksonException error) {
            return new Result(false, false, "INVALID_RESPONSE");
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final boolean readBody;
        private Flow.Subscription subscription;

        private LimitedBody(boolean readBody) {
            this.readBody = readBody;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            if (readBody) {
                subscription.request(1);
            } else {
                result.complete(new byte[0]);
                subscription.cancel();
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int size = buffer.remaining();
                if (size > MAX_RESPONSE_BYTES - bytes.size()) {
                    result.completeExceptionally(new ResponseTooLarge());
                    subscription.cancel();
                    return;
                }
                byte[] chunk = new byte[size];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }
    }

    private static final class ResponseTooLarge extends IOException {}
}
