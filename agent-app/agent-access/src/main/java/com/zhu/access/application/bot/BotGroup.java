package com.zhu.access.application.bot;

/** Bot 群白名单条目。 */
public record BotGroup(
        long id,
        String tenantId,
        String channel,
        String botId,
        String externalGroupId,
        String name,
        boolean enabled) {
}
