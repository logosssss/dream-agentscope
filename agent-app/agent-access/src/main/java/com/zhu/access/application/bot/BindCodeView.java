package com.zhu.access.application.bot;

/** 一次性绑定码响应；code 只在生成时返回一次。 */
public record BindCodeView(String code, String expiresAt) {
}
