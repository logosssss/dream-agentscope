package com.zhu.access.application.bot;

/** 外部 bot 用户到平台用户的绑定。 */
public record BotUserBinding(
        long id,
        String tenantId,
        String channel,
        String botId,
        String externalUserId,
        String userId) {
}
