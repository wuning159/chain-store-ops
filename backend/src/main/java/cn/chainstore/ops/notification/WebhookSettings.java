package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NoticeKind.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.source.ConfigurationProperty;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
class WebhookSettings {
    private static final int MAX_ESCALATION_HOURS = 720;
    private static final int MAX_SCOPE_LENGTH = 64;
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_SECRET_LENGTH = 512;
    private static final Pattern TARGET_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
    private static final Set<NoticeKind> SUPPORTED_EVENTS = Set.of(HANDOVER_REQUESTED, REVIEW_REQUESTED, FIX_RETURNED,
        ISSUE_OVERDUE, ISSUE_ESCALATED);
    private static final ConfigurationPropertyName CONFIGURATION = ConfigurationPropertyName.of("chainstore.notification.webhooks");
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final Map<String, Target> targets;
    private final List<Subscription> subscriptions;
    private final int escalationHours;

    @Autowired
    WebhookSettings(Environment environment, @Value("${chainstore.issue.escalation-hours:0}") int escalationHours) {
        this(rawConfiguration(environment), escalationHours);
    }

    WebhookSettings(String configuration, int escalationHours) {
        if (escalationHours < 0 || escalationHours > MAX_ESCALATION_HOURS) {
            throw new IllegalArgumentException("异常升级延时须为 0 至 " + MAX_ESCALATION_HOURS + " 小时");
        }
        this.escalationHours = escalationHours;
        List<Target> configured;
        try {
            configured = JSON.readValue(configuration, new TypeReference<List<Target>>() {});
        } catch (RuntimeException invalid) {
            // 解析错误可能包含带令牌的 URL 或签名密钥，启动日志只报告配置项。
            throw new IllegalArgumentException("CHAINSTORE_NOTIFICATION_WEBHOOKS 必须是有效的目标 JSON 数组");
        }
        if (configured == null) {
            throw new IllegalArgumentException("CHAINSTORE_NOTIFICATION_WEBHOOKS 必须是目标数组");
        }
        Map<String, Target> byId = new TreeMap<>();
        for (int index = 0; index < configured.size(); index++) {
            Target target = configured.get(index);
            if (!valid(target) || byId.putIfAbsent(target.id(), target) != null) {
                throw new IllegalArgumentException("Webhook 第 " + (index + 1) + " 个目标的配置无效或 ID 重复");
            }
        }
        this.targets = Collections.unmodifiableMap(byId);
        this.subscriptions = targets.values().stream().flatMap(target -> target.events().stream()
            .filter(kind -> kind != ISSUE_ESCALATED || escalationHours > 0)
            .map(kind -> new Subscription(target.id(), target.fingerprint(), kind))).toList();
    }

    List<Target> forEvent(NoticeKind kind) {
        return targets.values().stream().filter(target -> target.events().contains(kind)).toList();
    }

    Target target(String id) {
        return targets.get(id);
    }

    List<Subscription> subscriptions() {
        return subscriptions;
    }

    int escalationHours() {
        return escalationHours;
    }

    // 直接读取原始配置，避免 Spring 将令牌或密钥中的 ${...} 当作占位符解释。
    private static String rawConfiguration(Environment environment) {
        for (ConfigurationPropertySource source : ConfigurationPropertySources.get(environment)) {
            ConfigurationProperty value = source.getConfigurationProperty(CONFIGURATION);
            if (value != null) {
                return value.getValue().toString();
            }
        }
        return "[]";
    }

    private static boolean valid(Target target) {
        if (target == null || target.id() == null || !TARGET_ID.matcher(target.id()).matches()
                || target.provider() == null || !validScope(target.organizationId())
                || (target.storeId() != null && !validScope(target.storeId()))
                || target.events() == null || target.events().isEmpty()
                || !SUPPORTED_EVENTS.containsAll(target.events()) || !validUrl(target.url())) {
            return false;
        }
        if (target.provider() != Provider.WEWORK && (target.secret() == null || target.secret().isBlank()
                || target.secret().length() > MAX_SECRET_LENGTH)) {
            return false;
        }
        URI url = target.url();
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (target.provider() != Provider.WEBHOOK && url.getPort() != -1 && url.getPort() != 443) {
            return false;
        }
        return switch (target.provider()) {
            case WEBHOOK -> true;
            case WEWORK -> host.equals("qyapi.weixin.qq.com") && url.getRawPath().equals("/cgi-bin/webhook/send")
                && hasToken(url, "key");
            case DINGTALK -> host.equals("oapi.dingtalk.com") && url.getRawPath().equals("/robot/send")
                && hasToken(url, "access_token");
            case FEISHU -> host.equals("open.feishu.cn") && url.getRawQuery() == null
                && url.getRawPath().matches("/open-apis/bot/v2/hook/[A-Za-z0-9_-]+");
        };
    }

    private static boolean validScope(String id) {
        return id != null && !id.isBlank() && id.length() <= MAX_SCOPE_LENGTH && id.equals(id.strip());
    }

    private static boolean validUrl(URI url) {
        return url != null && "https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null
            && url.getRawUserInfo() == null && url.getRawFragment() == null && url.toString().length() <= MAX_URL_LENGTH;
    }

    private static boolean hasToken(URI url, String name) {
        String query = url.getRawQuery();
        return query != null && query.startsWith(name + "=") && query.length() > name.length() + 1
            && !query.contains("&");
    }

    enum Provider { WEBHOOK, WEWORK, DINGTALK, FEISHU }

    record Subscription(String targetId, String fingerprint, NoticeKind kind) {}

    record Target(String id, Provider provider, URI url, String secret, String organizationId, String storeId,
                  Set<NoticeKind> events) {
        Target {
            if (events != null) {
                events = Set.copyOf(events);
            }
        }

        // 只记录接收地址和范围的摘要，换签名密钥时仍可以投递原队列。
        String fingerprint() {
            String address = provider.name() + "\n" + url.toASCIIString() + "\n" + organizationId + "\n"
                + (storeId == null ? "" : storeId);
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                return HexFormat.of().formatHex(digest.digest(address.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException unavailable) {
                throw new IllegalStateException(unavailable);
            }
        }

        @Override
        public String toString() {
            return "WebhookTarget[id=" + id + ", provider=" + provider + "]";
        }
    }
}
