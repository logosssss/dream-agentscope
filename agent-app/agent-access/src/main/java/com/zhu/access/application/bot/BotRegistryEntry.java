package com.zhu.access.application.bot;

/**
 * Bot 注册信息。secretRef 是密钥引用名（环境变量/系统属性），不是密钥值。
 */
public record BotRegistryEntry(
        String botId,
        String tenantId,
        String channel,
        String name,
        boolean enabled,
        String secretRef) {
}
