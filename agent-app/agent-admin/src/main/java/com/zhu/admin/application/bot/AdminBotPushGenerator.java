package com.zhu.admin.application.bot;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.readmodel.entity.bot.BotPushSchedule;
import com.zhu.readmodel.entity.bot.BotGroup;
import com.zhu.readmodel.entity.bot.BotRegistry;
import com.zhu.readmodel.entity.bot.BotUserBinding;
import com.zhu.readmodel.persistence.bot.BotRegistryMapper;
import com.zhu.readmodel.persistence.bot.BotUserBindingMapper;
import com.zhu.readmodel.persistence.bot.BotGroupMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * AGENT 模式定时推送的内容生成：管理员进程调用用户进程内部 bot 入口，
 * 走与真实单聊相同的绑定/会话/记忆/额度管线，返回最终文本；随后再由推送入口发到 QQ。
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBotPushGenerator {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DEFAULT_BASE_URL = "http://127.0.0.1:8093";

    private final BotRegistryMapper registries;
    private final BotUserBindingMapper bindings;
    private final BotGroupMapper groups;

    public AdminBotPushGenerator(
            BotRegistryMapper registries, BotUserBindingMapper bindings, BotGroupMapper groups) {
        this.registries = registries;
        this.bindings = bindings;
        this.groups = groups;
    }

    /** 生成个性化文本；失败抛 BusinessException（由调度器记 last_status 与推送流水）。 */
    public String generate(BotPushSchedule schedule) {
        if (schedule == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "AGENT_SCHEDULE_MISSING");
        }
        if (schedule.getPrompt() == null || schedule.getPrompt().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "AGENT_PROMPT_EMPTY");
        }
        BotRegistry bot = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, schedule.getBotId()));
        if (bot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "bot not found");
        }
        if (!Boolean.TRUE.equals(bot.getEnabled())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "bot is disabled");
        }
        boolean groupTarget = "group".equalsIgnoreCase(schedule.getTargetType());
        if (!groupTarget && !"single".equalsIgnoreCase(schedule.getTargetType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "AGENT_TARGET_TYPE_INVALID");
        }
        BotGroup group = null;
        if (groupTarget) {
            group = groups.selectOne(Wrappers.<BotGroup>lambdaQuery()
                    .eq(BotGroup::getBotId, schedule.getBotId())
                    .eq(BotGroup::getExternalGroupId, schedule.getTargetId())
                    .eq(BotGroup::getEnabled, true));
            if (group == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "群不在白名单或未启用");
            }
        }
        String actor = groupTarget ? schedule.getActorExternalUserId() : schedule.getTargetId();
        if (groupTarget && (actor == null || actor.isBlank()) && group != null) {
            actor = group.getDefaultActorExternalUserId();
        }
        if (actor == null || actor.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "群生成推送需要归因用户（已绑定该 Bot）");
        }
        Long bound = bindings.selectCount(Wrappers.<BotUserBinding>lambdaQuery()
                .eq(BotUserBinding::getBotId, schedule.getBotId())
                .eq(BotUserBinding::getExternalUserId, actor));
        if (bound == null || bound == 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "归因用户尚未绑定该 Bot");
        }
        String secretRef = bot.getSecretRef();
        String secret = secretRef == null || secretRef.isBlank() ? null : env(secretRef.trim());
        if (secret == null || secret.isBlank()) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "bot signing secret is missing in admin process env");
        }
        String callerToken = env("AGENTSCOPE_CALLER_TOKEN");
        if (callerToken == null || callerToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "AGENTSCOPE_CALLER_TOKEN is missing in admin process env");
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("botId", schedule.getBotId());
            payload.put("channel", bot.getChannel());
            payload.put("externalMsgId", "schedule-" + schedule.getScheduleId() + "-" + System.currentTimeMillis());
            payload.put("externalUserId", actor);
            payload.put("externalChatId", schedule.getTargetId());
            payload.put("chatType", groupTarget ? "group" : "single");
            payload.put("mentioned", true);
            payload.put("text", schedule.getPrompt());
            String rawBody = JSON.writeValueAsString(payload);
            String timestamp = Long.toString(System.currentTimeMillis() / 1000L);
            String nonce = UUID.randomUUID().toString();
            String signature = hmacHex(secret, timestamp + "\n" + nonce + "\n" + rawBody);
            if (signature == null) {
                throw new BusinessException(ErrorCode.INTERNAL, "bot signer unavailable");
            }
            String base = env("BOT_SAAS_BASE_URL");
            if (base == null || base.isBlank()) {
                base = DEFAULT_BASE_URL;
            }
            String url = base.replaceAll("/+$", "") + "/api/internal/bot/chat/stream";
            HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(180))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "text/event-stream")
                    .header("X-Caller-Token", callerToken)
                    .header("X-Request-Id", "push-gen-" + UUID.randomUUID())
                    .header("X-Bot-Timestamp", timestamp)
                    .header("X-Bot-Nonce", nonce)
                    .header("X-Bot-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                String detail = response.body() == null ? "" : response.body();
                throw new BusinessException(
                        ErrorCode.UNAVAILABLE,
                        "agent generate failed: HTTP " + response.statusCode() + " " + truncate(detail, 120));
            }
            String text = aggregateSse(response.body());
            if (text == null || text.isBlank()) {
                throw new BusinessException(ErrorCode.UNAVAILABLE, "EMPTY_AGENT_REPLY");
            }
            return text.trim();
        } catch (BusinessException error) {
            throw error;
        } catch (Exception error) {
            throw new BusinessException(
                    ErrorCode.UNAVAILABLE, "agent generate failed: " + error.getClass().getSimpleName());
        }
    }

    /** 解析用户进程内部 chat SSE（agent_result 优先，否则拼接 text_block_delta）。 */
    static String aggregateSse(String raw) {
        StringBuilder delta = new StringBuilder();
        String result = null;
        String failure = null;
        for (String rawLine : (raw == null ? "" : raw).split("\\r?\\n")) {
            String line = rawLine.trim();
            if (!line.startsWith("data:")) {
                continue;
            }
            String data = line.substring(5).trim();
            if (data.isEmpty()) {
                continue;
            }
            try {
                JsonNode event = JSON.readTree(data);
                String type = event.path("type").asText("");
                String text = event.path("text").asText("");
                if ("text_block_delta".equals(type)) {
                    delta.append(text);
                } else if ("agent_result".equals(type)) {
                    result = text;
                } else if ("error".equals(type)) {
                    failure = text;
                }
            } catch (Exception ignored) {
                // 非 JSON data 行不参与聚合
            }
        }
        if (failure != null && !failure.isBlank()) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "AGENT_ERROR: " + truncate(failure, 100));
        }
        String text = result != null ? result : delta.toString();
        return text == null ? "" : text;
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

    private static String env(String key) {
        String value = System.getenv(key);
        return value == null ? System.getProperty(key) : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
