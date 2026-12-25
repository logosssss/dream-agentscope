package com.zhu.admin.application.bot;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.readmodel.entity.bot.BotGroup;
import com.zhu.readmodel.entity.bot.BotRegistry;
import com.zhu.readmodel.entity.bot.BotUserBinding;
import com.zhu.readmodel.persistence.bot.BotGroupMapper;
import com.zhu.readmodel.persistence.bot.BotRegistryMapper;
import com.zhu.readmodel.persistence.bot.BotUserBindingMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** 管理端 Bot 配置、外部用户绑定与群白名单。MyBatis-Plus Mapper 访问；密钥只保存引用名。 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotService {

    private static final Pattern BOT_ID = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{1,63}");
    private static final Pattern SECRET_REF = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DEFAULT_PUSH_URL = "http://127.0.0.1:5140/dream-saas/push";

    private final BotRegistryMapper registries;
    private final BotUserBindingMapper bindings;
    private final BotGroupMapper groups;

    public AdminBotService(
            BotRegistryMapper registries, BotUserBindingMapper bindings, BotGroupMapper groups) {
        this.registries = registries;
        this.bindings = bindings;
        this.groups = groups;
    }

    public record BotRow(
            long id, String botId, String tenantId, String channel, String name,
            boolean enabled, String secretRef, long bindings, String createdAt) {
    }

    public record BotRequest(
            String botId, String tenantId, String channel, String name, String secretRef, Boolean enabled) {
    }

    public record BindingRow(
            long id, String tenantId, String channel, String botId, String botName,
            String externalUserId, String userId, String createdAt) {
    }

    public record GroupRow(
            long id, String tenantId, String channel, String botId, String externalGroupId,
            String name, String defaultActorExternalUserId, boolean enabled, String createdAt) {
    }

    public record GroupRequest(
            String botId, String externalGroupId, String name,
            String defaultActorExternalUserId, Boolean enabled) {
    }

    public record PushRequest(String botId, String targetType, String targetId, String text) {
    }

    public record PushResult(boolean accepted, String pushKey) {
    }

    public record PushPartStatus(int partNo, String status, int attempts, String errorCode, String sentAt) {
    }

    /** 微信 ClawBot（iLink）通道：仅私聊、只能在用户最近消息的上下文内回复。 */
    public static final String WEIXIN_ILINK = "weixin-ilink";

    public static boolean isWeixinIlink(String channel) {
        return WEIXIN_ILINK.equals(channel);
    }

    /** 主动推送固定文本：目标必须是已绑定单聊用户或已启用群白名单；经 Koishi 内部入口写入 outbox。 */
    public PushResult pushBot(PushRequest request) {
        if (request == null || !notBlank(request.botId()) || !notBlank(request.targetId())
                || !notBlank(request.text()) || !notBlank(request.targetType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "botId、targetType、targetId、text 必填");
        }
        String botId = request.botId().trim();
        String targetType = request.targetType().trim().toLowerCase();
        String targetId = request.targetId().trim();
        if (!"single".equals(targetType) && !"group".equals(targetType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "targetType 必须是 single 或 group");
        }
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId));
        if (bot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        if (!Boolean.TRUE.equals(bot.getEnabled())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "bot is disabled");
        }
        if (isWeixinIlink(bot.getChannel())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "微信 ClawBot 通道不支持主动推送：只能在用户最近一条消息的上下文内回复");
        }
        if ("single".equals(targetType)) {
            Long count = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                    .eq(BotUserBinding::getBotId, botId)
                    .eq(BotUserBinding::getExternalUserId, targetId));
            if (count == null || count == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "外部用户尚未绑定该 Bot");
            }
        } else {
            BotGroup group = groups.selectOne(Wrappers.<BotGroup>lambdaQuery()
                    .eq(BotGroup::getBotId, botId)
                    .eq(BotGroup::getExternalGroupId, targetId)
                    .eq(BotGroup::getEnabled, true));
            if (group == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "群不在白名单或未启用");
            }
        }
        String secretRef = bot.getSecretRef();
        String secret = secretRef == null || secretRef.isBlank() ? null : env(secretRef.trim());
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "bot signing secret is missing in admin process env");
        }
        String platform = bot.getChannel();
        String text = request.text();
        String timestamp = Long.toString(System.currentTimeMillis() / 1000L);
        String nonce = UUID.randomUUID().toString();
        String canonical = String.join("\n",
                timestamp, nonce, botId, platform, targetType, targetId, text);
        String signature = hmacHex(secret, canonical);
        if (signature == null) {
            throw new BusinessException(ErrorCode.INTERNAL, "bot push signer unavailable");
        }
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("botId", botId);
            body.put("platform", platform);
            body.put("chatType", targetType);
            body.put("targetId", targetId);
            body.put("text", text);
            String rawBody = JSON.writeValueAsString(body);
            String url = env("BOT_GATEWAY_PUSH_URL");
            if (url == null || url.isBlank()) {
                url = DEFAULT_PUSH_URL;
            }
            HttpClient client = HttpClient.newBuilder()
                    // Koishi 的 ws 层会把明文 HTTP/2 的 Upgrade: h2c 当作 WebSocket upgrade，
                    // 对 POST 返回 405 Invalid HTTP method；内部推送固定使用 HTTP/1.1。
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Bot-Timestamp", timestamp)
                    .header("X-Bot-Nonce", nonce)
                    .header("X-Bot-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(
                    httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 202 && response.statusCode() != 200) {
                String detail = response.body() == null ? "" : response.body();
                if (detail.length() > 180) {
                    detail = detail.substring(0, 180);
                }
                throw new BusinessException(
                        ErrorCode.UNAVAILABLE,
                        "bot gateway push failed: HTTP " + response.statusCode() + " " + detail);
            }
            String pushKey = "";
            if (response.body() != null && !response.body().isBlank()) {
                JsonNode node = JSON.readTree(response.body());
                pushKey = node.path("pushKey").asText("");
            }
            return new PushResult(true, pushKey);
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(
                    ErrorCode.UNAVAILABLE,
                    "bot gateway push failed: " + error.getClass().getSimpleName());
        }
    }

    private static String env(String key) {
        String value = System.getenv(key);
        return value == null ? System.getProperty(key) : value;
    }

    /** 查询 Koishi outbox 中的主动推送实际出站状态；签名串字段为 timestamp,nonce,botId,pushKey。 */
    public List<PushPartStatus> queryPushStatus(String botId, String pushKey) {
        if (!notBlank(botId) || !notBlank(pushKey)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "botId、pushKey 必填");
        }
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId.trim()));
        if (bot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        String secretRef = bot.getSecretRef();
        String secret = secretRef == null || secretRef.isBlank() ? null : env(secretRef.trim());
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "bot signing secret is missing in admin process env");
        }
        String timestamp = Long.toString(System.currentTimeMillis() / 1000L);
        String nonce = UUID.randomUUID().toString();
        String key = pushKey.trim();
        String canonical = String.join("\n", timestamp, nonce, botId.trim(), key);
        String signature = hmacHex(secret, canonical);
        if (signature == null) {
            throw new BusinessException(ErrorCode.INTERNAL, "bot push signer unavailable");
        }
        try {
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("botId", botId.trim());
            body.put("pushKey", key);
            String rawBody = JSON.writeValueAsString(body);
            String base = env("BOT_GATEWAY_PUSH_URL");
            if (base == null || base.isBlank()) {
                base = DEFAULT_PUSH_URL;
            }
            base = base.replaceAll("/+$", "");
            String url = base + "/status";
            HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Bot-Timestamp", timestamp)
                    .header("X-Bot-Nonce", nonce)
                    .header("X-Bot-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(
                    httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                String detail = response.body() == null ? "" : response.body();
                if (detail.length() > 180) {
                    detail = detail.substring(0, 180);
                }
                throw new BusinessException(
                        ErrorCode.UNAVAILABLE,
                        "bot gateway push status failed: HTTP " + response.statusCode() + " " + detail);
            }
            JsonNode root = JSON.readTree(response.body());
            List<PushPartStatus> result = new ArrayList<>();
            JsonNode parts = root.path("parts");
            if (parts.isArray()) {
                for (JsonNode part : parts) {
                    result.add(new PushPartStatus(
                            part.path("partNo").asInt(0),
                            part.path("status").asText(""),
                            part.path("attempts").asInt(0),
                            part.path("errorCode").isNull() ? null : part.path("errorCode").asText(null),
                            part.path("sentAt").isNull() ? null : part.path("sentAt").asText(null)));
                }
            }
            return result;
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(
                    ErrorCode.UNAVAILABLE,
                    "bot gateway push status failed: " + error.getClass().getSimpleName());
        }
    }

    private static String hmacHex(String secret, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return null;
        }
    }

    public List<BotRow> listBots() {
        List<BotRegistry> rows = registries.selectList(Wrappers.<BotRegistry>lambdaQuery()
                .orderByDesc(BotRegistry::getId)
                .last("LIMIT 200"));
        return rows.stream().map(row -> botRow(row, countBindings(row.getBotId()))).toList();
    }

    private long countBindings(String botId) {
        Long count = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                .eq(BotUserBinding::getBotId, botId));
        return count == null ? 0L : count;
    }

    /** 新增或更新 Bot 配置；不改平台凭证（由适配器环境变量管理）。 */
    public BotRow saveBot(BotRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "bot config is required");
        }
        String botId = trim(request.botId());
        String tenantId = trim(request.tenantId());
        String channel = trim(request.channel()).toLowerCase();
        String name = trim(request.name());
        String secretRef = trim(request.secretRef());
        if (botId == null || !BOT_ID.matcher(botId).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "botId 只允许字母数字下划线连字符，2-64 位");
        }
        if (tenantId == null || tenantId.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "tenantId 必填且不超过 64 字符");
        }
        if (!"wecom".equals(channel) && !"wechat".equals(channel) && !"qq".equals(channel)
                && !WEIXIN_ILINK.equals(channel)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "channel 必须是 wecom / wechat / qq / weixin-ilink");
        }
        if (name == null || name.length() > 128) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "name 必填且不超过 128 字符");
        }
        if (secretRef != null && !SECRET_REF.matcher(secretRef).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "secretRef 只能填环境变量/属性名，不能填密钥");
        }
        boolean enabled = request.enabled() == null || request.enabled();
        BotRegistry existing = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId));
        if (existing == null) {
            BotRegistry entity = new BotRegistry();
            entity.setBotId(botId);
            entity.setTenantId(tenantId);
            entity.setChannel(channel);
            entity.setName(name);
            entity.setEnabled(enabled);
            entity.setSecretRef(secretRef);
            registries.insert(entity);
        } else {
            registries.update(null, Wrappers.<BotRegistry>lambdaUpdate()
                    .eq(BotRegistry::getBotId, botId)
                    .set(BotRegistry::getTenantId, tenantId)
                    .set(BotRegistry::getChannel, channel)
                    .set(BotRegistry::getName, name)
                    .set(BotRegistry::getEnabled, enabled)
                    .set(BotRegistry::getSecretRef, secretRef));
        }
        BotRegistry row = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId));
        if (row == null) {
            throw new BusinessException(ErrorCode.INTERNAL, "bot config save failed");
        }
        return botRow(row, countBindings(botId));
    }

    public boolean setBotEnabled(String botId, boolean enabled) {
        int updated = registries.update(null, Wrappers.<BotRegistry>lambdaUpdate()
                .eq(BotRegistry::getBotId, trim(botId))
                .set(BotRegistry::getEnabled, enabled));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        return true;
    }

    public List<BindingRow> listBindings(String tenantId, String botId) {
        List<BotUserBinding> rows = bindings.selectList(Wrappers.<BotUserBinding>lambdaQuery()
                .eq(notBlank(tenantId), BotUserBinding::getTenantId, trim(tenantId))
                .eq(notBlank(botId), BotUserBinding::getBotId, trim(botId))
                .orderByDesc(BotUserBinding::getId)
                .last("LIMIT 200"));
        Map<String, String> names = new HashMap<>();
        List<String> botIds = rows.stream().map(BotUserBinding::getBotId).distinct().toList();
        if (!botIds.isEmpty()) {
            for (BotRegistry registry : registries.selectList(Wrappers.<BotRegistry>lambdaQuery()
                    .in(BotRegistry::getBotId, botIds))) {
                names.put(registry.getBotId(), registry.getName() == null ? "" : registry.getName());
            }
        }
        return rows.stream().map(row -> new BindingRow(
                row.getId(),
                row.getTenantId(),
                row.getChannel(),
                row.getBotId(),
                names.getOrDefault(row.getBotId(), ""),
                row.getExternalUserId(),
                row.getUserId(),
                time(row.getCreatedAt()))).toList();
    }

    public boolean deleteBinding(long id) {
        int updated = bindings.deleteById(id);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "binding not found");
        }
        return true;
    }

    public List<GroupRow> listGroups(String botId) {
        List<BotGroup> rows = groups.selectList(Wrappers.<BotGroup>lambdaQuery()
                .eq(notBlank(botId), BotGroup::getBotId, trim(botId))
                .orderByDesc(BotGroup::getId)
                .last("LIMIT 200"));
        return rows.stream().map(AdminBotService::group).toList();
    }

    public GroupRow saveGroup(GroupRequest request) {
        if (request == null || !notBlank(request.botId()) || !notBlank(request.externalGroupId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "botId 与 externalGroupId 必填");
        }
        String botId = request.botId().trim();
        String groupId = request.externalGroupId().trim();
        if (groupId.length() > 128 || (request.name() != null && request.name().length() > 128)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "群标识或名称过长");
        }
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId));
        if (bot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        if (isWeixinIlink(bot.getChannel())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "微信 ClawBot 通道不支持群聊");
        }
        boolean enabled = request.enabled() == null || request.enabled();
        String defaultActor = trim(request.defaultActorExternalUserId());
        if (defaultActor != null) {
            Long actorBound = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                    .eq(BotUserBinding::getBotId, botId)
                    .eq(BotUserBinding::getExternalUserId, defaultActor));
            if (actorBound == null || actorBound == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "默认归因用户尚未绑定该 Bot");
            }
        }
        BotGroup existing = groups.selectOne(Wrappers.<BotGroup>lambdaQuery()
                .eq(BotGroup::getBotId, botId)
                .eq(BotGroup::getExternalGroupId, groupId));
        if (existing == null) {
            BotGroup entity = new BotGroup();
            entity.setTenantId(bot.getTenantId());
            entity.setChannel(bot.getChannel());
            entity.setBotId(botId);
            entity.setExternalGroupId(groupId);
            entity.setName(request.name());
            entity.setDefaultActorExternalUserId(defaultActor);
            entity.setEnabled(enabled);
            groups.insert(entity);
        } else {
            groups.update(null, Wrappers.<BotGroup>lambdaUpdate()
                    .eq(BotGroup::getId, existing.getId())
                    .set(BotGroup::getName, request.name())
                    .set(BotGroup::getDefaultActorExternalUserId, defaultActor)
                    .set(BotGroup::getEnabled, enabled));
        }
        BotGroup saved = groups.selectOne(Wrappers.<BotGroup>lambdaQuery()
                .eq(BotGroup::getBotId, botId)
                .eq(BotGroup::getExternalGroupId, groupId));
        if (saved == null) {
            throw new BusinessException(ErrorCode.INTERNAL, "group save failed");
        }
        return group(saved);
    }

    public boolean setGroupEnabled(long id, boolean enabled) {
        int updated = groups.update(null, Wrappers.<BotGroup>lambdaUpdate()
                .eq(BotGroup::getId, id)
                .set(BotGroup::getEnabled, enabled));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "group not found");
        }
        return true;
    }

    private static BotRow botRow(BotRegistry row, long bindings) {
        return new BotRow(
                row.getId() == null ? 0L : row.getId(),
                row.getBotId(),
                row.getTenantId(),
                row.getChannel(),
                row.getName(),
                Boolean.TRUE.equals(row.getEnabled()),
                row.getSecretRef() == null ? "" : row.getSecretRef(),
                bindings,
                time(row.getCreatedAt()));
    }

    private static GroupRow group(BotGroup row) {
        return new GroupRow(
                row.getId(),
                row.getTenantId(),
                row.getChannel(),
                row.getBotId(),
                row.getExternalGroupId(),
                row.getName(),
                row.getDefaultActorExternalUserId(),
                Boolean.TRUE.equals(row.getEnabled()),
                time(row.getCreatedAt()));
    }

    private static String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME);
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
