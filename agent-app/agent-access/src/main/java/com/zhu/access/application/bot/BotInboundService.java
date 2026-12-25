package com.zhu.access.application.bot;

import com.zhu.access.application.chat.BotChatAppService;
import com.zhu.common.exception.BusinessException;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * 用户进程内部 bot 入口的业务编排：绑定命令、单聊执行、群白名单/@ 校验。
 *
 * <p>群聊按群级 principal 共享会话：触发者过额度/归因，运行时主体是独立群命名空间，
 * 不读写任何人的个人记忆。群必须在白名单中；平台侧是否要求 @bot 由适配器配置决定。</p>
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotInboundService {

    private static final Pattern BIND_COMMAND =
            Pattern.compile("^\\s*(?:绑定|bind)\\s+([A-Za-z0-9]{4,32})\\s*$", Pattern.CASE_INSENSITIVE);

    private final BotBindService bindings;
    private final BotChatAppService chats;

    public BotInboundService(BotBindService bindings, BotChatAppService chats) {
        this.bindings = bindings;
        this.chats = chats;
    }

    public Flux<AgentStreamEvent> handle(BotRegistryEntry bot, BotChatRequest request) {
        validate(request);
        String text = request.text().trim();
        if (request.isGroup()) {
            return group(bot, request, text);
        }
        return single(bot, request, text);
    }

    private Flux<AgentStreamEvent> single(BotRegistryEntry bot, BotChatRequest request, String text) {
        Matcher command = BIND_COMMAND.matcher(text);
        if (command.matches()) {
            try {
                bindings.bindByCode(
                        bot.tenantId(), command.group(1), bot.channel(), bot.botId(), request.externalUserId());
                return reply("绑定成功。现在可以开始聊天了。");
            } catch (BusinessException error) {
                return reply("绑定失败：" + error.getMessage());
            }
        }
        Optional<BotUserBinding> binding = bindings.findBinding(bot.botId(), request.externalUserId());
        if (binding.isEmpty() || !bot.tenantId().equals(binding.get().tenantId())) {
            return reply("当前账号尚未绑定平台账号。请先登录 Dream-SaaS 网页，在「绑定管理」生成绑定码，"
                    + "然后在这里发送：绑定 <绑定码>");
        }
        String sessionId = sessionId("single", bot.tenantId(), bot.botId(), request.externalUserId());
        return chats.stream(bot.tenantId(), binding.get().userId(), sessionId, text);
    }

    private Flux<AgentStreamEvent> group(BotRegistryEntry bot, BotChatRequest request, String text) {
        if (request.externalChatId() == null || request.externalChatId().isBlank()) {
            return reply("群聊标识缺失，无法处理。");
        }
        Optional<BotGroup> group = bindings.findEnabledGroup(bot.botId(), request.externalChatId());
        if (group.isEmpty() || !bot.tenantId().equals(group.get().tenantId())) {
            return reply("本群尚未开通搭子服务，请联系管理员。");
        }
        Optional<BotUserBinding> binding = bindings.findBinding(bot.botId(), request.externalUserId());
        if (binding.isEmpty() || !bot.tenantId().equals(binding.get().tenantId())) {
            return reply("请先与机器人单聊发送绑定码完成绑定，再在群里 @我。");
        }
        String sessionId = sessionId("group", bot.tenantId(), bot.botId(), request.externalChatId());
        String principal = groupPrincipal(bot.tenantId(), bot.botId(), request.externalChatId());
        return chats.streamGroup(bot.tenantId(), binding.get().userId(), principal, sessionId, text);
    }

    private static void validate(BotChatRequest request) {
        if (request == null || blank(request.botId()) || blank(request.channel())
                || blank(request.externalMsgId()) || blank(request.externalUserId())
                || blank(request.externalChatId()) || request.text() == null || request.text().isBlank()) {
            throw new BusinessException(com.zhu.common.exception.ErrorCode.BAD_REQUEST, "bot chat request is invalid");
        }
        String type = request.chatType() == null ? "single" : request.chatType().trim().toLowerCase();
        if (!type.equals("single") && !type.equals("group")) {
            throw new BusinessException(
                    com.zhu.common.exception.ErrorCode.BAD_REQUEST, "chatType must be single or group");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Flux<AgentStreamEvent> reply(String text) {
        return Flux.just(new AgentStreamEvent(AgentStreamEvent.AGENT_RESULT, text));
    }

    /** 稳定派生 bot 会话 id，避免同用户/bot 每轮换 session。 */
    static String sessionId(String prefix, String tenantId, String botId, String externalId) {
        String raw = tenantId + "|" + botId + "|" + externalId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "bot-" + prefix + "-" + HexFormat.of().formatHex(digest).substring(0, 32);
        } catch (Exception error) {
            throw new IllegalStateException("sha256 unavailable", error);
        }
    }

    /** 群级运行主体：与会话 id 分开派生，只进入运行时/记忆命名空间，不映射到平台用户。 */
    static String groupPrincipal(String tenantId, String botId, String externalGroupId) {
        String raw = "principal|" + tenantId + "|" + botId + "|" + externalGroupId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "bot-group-" + HexFormat.of().formatHex(digest).substring(0, 32);
        } catch (Exception error) {
            throw new IllegalStateException("sha256 unavailable", error);
        }
    }
}
