package com.zhu.access.application.bot;

/**
 * 适配器 → 用户进程内部入口的消息体。
 * tenant/user 不在这里传，由用户进程查绑定表解析。
 */
public record BotChatRequest(
        String botId,
        String channel,
        String externalMsgId,
        String externalUserId,
        String externalChatId,
        String chatType,
        Boolean mentioned,
        String text) {

    public boolean isGroup() {
        return "group".equalsIgnoreCase(chatType);
    }

    public boolean isMentioned() {
        return Boolean.TRUE.equals(mentioned);
    }
}
