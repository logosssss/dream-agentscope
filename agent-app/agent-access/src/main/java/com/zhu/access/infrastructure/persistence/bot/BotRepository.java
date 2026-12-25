package com.zhu.access.infrastructure.persistence.bot;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhu.access.application.bot.BotBindingView;
import com.zhu.access.application.bot.BotGroup;
import com.zhu.access.application.bot.BotRegistryEntry;
import com.zhu.access.application.bot.BotUserBinding;
import com.zhu.common.util.UtcTimes;
import com.zhu.readmodel.entity.bot.BotBindCode;
import com.zhu.readmodel.entity.bot.BotRegistry;
import com.zhu.readmodel.persistence.bot.BotBindCodeMapper;
import com.zhu.readmodel.persistence.bot.BotGroupMapper;
import com.zhu.readmodel.persistence.bot.BotRegistryMapper;
import com.zhu.readmodel.persistence.bot.BotUserBindingMapper;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * Bot 绑定/注册白名单读写。MyBatis-Plus Mapper 访问，不含平台密钥，只存 secret_ref。
 * 仅 MySQL 打开时装配。
 */
@Repository
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotRepository {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final BotRegistryMapper registries;
    private final BotBindCodeMapper codes;
    private final BotUserBindingMapper bindings;
    private final BotGroupMapper groups;

    public BotRepository(
            BotRegistryMapper registries,
            BotBindCodeMapper codes,
            BotUserBindingMapper bindings,
            BotGroupMapper groups) {
        this.registries = registries;
        this.codes = codes;
        this.bindings = bindings;
        this.groups = groups;
    }

    /** 只返回启用且渠道匹配的 bot。 */
    public Optional<BotRegistryEntry> findEnabledBot(String botId, String channel) {
        BotRegistry row = registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId)
                .eq(BotRegistry::getChannel, channel)
                .eq(BotRegistry::getEnabled, true));
        return Optional.ofNullable(row).map(BotRepository::registry);
    }

    public Optional<BotRegistryEntry> findBot(String botId) {
        return Optional.ofNullable(registries.selectOne(Wrappers.<BotRegistry>lambdaQuery()
                .eq(BotRegistry::getBotId, botId))).map(BotRepository::registry);
    }

    private static BotRegistryEntry registry(BotRegistry row) {
        return new BotRegistryEntry(
                row.getBotId(),
                row.getTenantId(),
                row.getChannel(),
                row.getName(),
                Boolean.TRUE.equals(row.getEnabled()),
                row.getSecretRef());
    }

    public Optional<BotUserBinding> findBinding(String botId, String externalUserId) {
        com.zhu.readmodel.entity.bot.BotUserBinding row = bindings.selectOne(
                Wrappers.<com.zhu.readmodel.entity.bot.BotUserBinding>lambdaQuery()
                        .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getBotId, botId)
                        .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getExternalUserId, externalUserId));
        return Optional.ofNullable(row).map(BotRepository::binding);
    }

    private static BotUserBinding binding(com.zhu.readmodel.entity.bot.BotUserBinding row) {
        return new BotUserBinding(
                row.getId(),
                row.getTenantId(),
                row.getChannel(),
                row.getBotId(),
                row.getExternalUserId(),
                row.getUserId());
    }

    /** 同一外部账号已有绑定时，只有同一平台用户重复绑定才算成功。 */
    public boolean tryInsertBinding(
            String tenantId, String channel, String botId, String externalUserId, String userId) {
        Optional<BotUserBinding> existing = findBinding(botId, externalUserId);
        if (existing.isPresent()) {
            return existing.get().tenantId().equals(tenantId) && existing.get().userId().equals(userId);
        }
        com.zhu.readmodel.entity.bot.BotUserBinding entity =
                new com.zhu.readmodel.entity.bot.BotUserBinding();
        entity.setTenantId(tenantId);
        entity.setChannel(channel);
        entity.setBotId(botId);
        entity.setExternalUserId(externalUserId);
        entity.setUserId(userId);
        try {
            bindings.insert(entity);
            return true;
        } catch (DuplicateKeyException race) {
            return findBinding(botId, externalUserId)
                    .map(b -> b.tenantId().equals(tenantId) && b.userId().equals(userId))
                    .orElse(false);
        }
    }

    public List<BotBindingView> listUserBindings(String tenantId, String userId) {
        List<com.zhu.readmodel.entity.bot.BotUserBinding> rows = bindings.selectList(
                Wrappers.<com.zhu.readmodel.entity.bot.BotUserBinding>lambdaQuery()
                        .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getTenantId, tenantId)
                        .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getUserId, userId)
                        .orderByDesc(com.zhu.readmodel.entity.bot.BotUserBinding::getId)
                        .last("LIMIT 100"));
        Map<String, String> names = new HashMap<>();
        List<String> botIds = new ArrayList<>();
        for (com.zhu.readmodel.entity.bot.BotUserBinding row : rows) {
            if (!names.containsKey(row.getBotId())) {
                botIds.add(row.getBotId());
            }
        }
        if (!botIds.isEmpty()) {
            for (BotRegistry registry : registries.selectList(Wrappers.<BotRegistry>lambdaQuery()
                    .in(BotRegistry::getBotId, botIds))) {
                names.put(registry.getBotId(), registry.getName() == null ? "" : registry.getName());
            }
        }
        return rows.stream().map(row -> new BotBindingView(
                row.getId(),
                row.getChannel(),
                row.getBotId(),
                names.getOrDefault(row.getBotId(), ""),
                row.getExternalUserId(),
                time(row.getCreatedAt()))).toList();
    }

    public int deleteUserBinding(long id, String tenantId, String userId) {
        return bindings.delete(Wrappers.<com.zhu.readmodel.entity.bot.BotUserBinding>lambdaQuery()
                .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getId, id)
                .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getTenantId, tenantId)
                .eq(com.zhu.readmodel.entity.bot.BotUserBinding::getUserId, userId));
    }

    public int countRecentBindCodes(String tenantId, String userId, LocalDateTime since) {
        Long count = codes.selectCount(Wrappers.<BotBindCode>lambdaQuery()
                .eq(BotBindCode::getTenantId, tenantId)
                .eq(BotBindCode::getUserId, userId)
                .ge(BotBindCode::getCreatedAt, since));
        return count == null ? 0 : count.intValue();
    }

    public void insertBindCode(String codeHash, String tenantId, String userId, LocalDateTime expiresAt) {
        BotBindCode entity = new BotBindCode();
        entity.setCodeHash(codeHash);
        entity.setTenantId(tenantId);
        entity.setUserId(userId);
        entity.setExpiresAt(expiresAt);
        codes.insert(entity);
    }

    /** 一次性消费：仅未使用且未过期可成功；返回绑定码所属 user_id。 */
    public Optional<String> consumeBindCode(String codeHash, String tenantId) {
        BotBindCode row = codes.selectOne(Wrappers.<BotBindCode>lambdaQuery()
                .eq(BotBindCode::getCodeHash, codeHash)
                .eq(BotBindCode::getTenantId, tenantId));
        if (row == null || row.getUsedAt() != null || row.getExpiresAt() == null
                || !row.getExpiresAt().isAfter(UtcTimes.now())) {
            return Optional.empty();
        }
        int updated = codes.consume(codeHash, tenantId, UtcTimes.now());
        return updated == 1 ? Optional.of(row.getUserId()) : Optional.empty();
    }

    public Optional<BotGroup> findEnabledGroup(String botId, String externalGroupId) {
        com.zhu.readmodel.entity.bot.BotGroup row = groups.selectOne(
                Wrappers.<com.zhu.readmodel.entity.bot.BotGroup>lambdaQuery()
                        .eq(com.zhu.readmodel.entity.bot.BotGroup::getBotId, botId)
                        .eq(com.zhu.readmodel.entity.bot.BotGroup::getExternalGroupId, externalGroupId)
                        .eq(com.zhu.readmodel.entity.bot.BotGroup::getEnabled, true));
        return Optional.ofNullable(row).map(g -> new BotGroup(
                g.getId(), g.getTenantId(), g.getChannel(), g.getBotId(),
                g.getExternalGroupId(), g.getName(), Boolean.TRUE.equals(g.getEnabled())));
    }

    private static String time(LocalDateTime value) {
        return value == null ? "" : value.format(TIME);
    }
}