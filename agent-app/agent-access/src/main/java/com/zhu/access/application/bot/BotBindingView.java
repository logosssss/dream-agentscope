package com.zhu.access.application.bot;

/** 用户端绑定列表行。 */
public record BotBindingView(
        long id,
        String channel,
        String botId,
        String botName,
        String externalUserId,
        String createdAt) {
}
