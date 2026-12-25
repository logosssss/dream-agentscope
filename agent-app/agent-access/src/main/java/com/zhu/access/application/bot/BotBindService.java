package com.zhu.access.application.bot;

import com.zhu.access.infrastructure.persistence.bot.BotRepository;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.common.util.UtcTimes;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Bot 绑定码生成、外部用户绑定与解绑。绑定码只返回一次，数据库只存 SHA-256。
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotBindService {

    /** 排除 0/O/1/I 等易混字符。 */
    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private static final int CODE_LENGTH = 8;

    private static final int CODE_TTL_MINUTES = 10;

    private static final int MAX_CODES_PER_HOUR = 5;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final BotRepository repository;

    public BotBindService(BotRepository repository) {
        this.repository = repository;
    }

    /** 生成一次性绑定码；同一用户每小时最多 5 个。 */
    public BindCodeView generate(String tenantId, String userId) {
        requireUser(tenantId, userId);
        LocalDateTime now = UtcTimes.now();
        if (repository.countRecentBindCodes(tenantId, userId, now.minusHours(1)) >= MAX_CODES_PER_HOUR) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED, "绑定码生成过于频繁，请稍后再试");
        }
        String code = newCode();
        LocalDateTime expiresAt = now.plusMinutes(CODE_TTL_MINUTES);
        repository.insertBindCode(hash(code), tenantId, userId, expiresAt);
        return new BindCodeView(code, expiresAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
    }

    public List<BotBindingView> list(String tenantId, String userId) {
        requireUser(tenantId, userId);
        return repository.listUserBindings(tenantId, userId);
    }

    /** 解绑当前用户自己的绑定。 */
    public boolean unbind(String tenantId, String userId, long bindingId) {
        requireUser(tenantId, userId);
        int deleted = repository.deleteUserBinding(bindingId, tenantId, userId);
        if (deleted == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "binding not found");
        }
        return true;
    }

    /**
     * 消费一次性绑定码并建立外部用户 → 平台用户绑定。
     * 同一外部账号已经绑定其他平台用户时拒绝，不静默覆盖。
     */
    public String bindByCode(
            String tenantId, String code, String channel, String botId, String externalUserId) {
        if (tenantId == null || tenantId.isBlank()
                || code == null || code.isBlank()
                || channel == null || channel.isBlank()
                || botId == null || botId.isBlank()
                || externalUserId == null || externalUserId.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "绑定信息不完整");
        }
        String normalized = code.trim().toUpperCase();
        Optional<String> userId = repository.consumeBindCode(hash(normalized), tenantId);
        if (userId.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "绑定码无效或已过期，请重新生成");
        }
        String platformUserId = userId.get();
        if (!repository.tryInsertBinding(tenantId, channel, botId, externalUserId, platformUserId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "该账号已绑定其他平台用户，请先解绑");
        }
        return platformUserId;
    }

    public Optional<BotRegistryEntry> findEnabledBot(String botId, String channel) {
        return repository.findEnabledBot(botId, channel);
    }

    public Optional<BotUserBinding> findBinding(String botId, String externalUserId) {
        return repository.findBinding(botId, externalUserId);
    }

    public Optional<BotGroup> findEnabledGroup(String botId, String externalGroupId) {
        return repository.findEnabledGroup(botId, externalGroupId);
    }

    private static void requireUser(String tenantId, String userId) {
        if (tenantId == null || tenantId.isBlank() || userId == null || userId.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "login is required");
        }
    }

    private static String newCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        }
        return code.toString();
    }

    static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception error) {
            throw new IllegalStateException("sha256 unavailable", error);
        }
    }
}
