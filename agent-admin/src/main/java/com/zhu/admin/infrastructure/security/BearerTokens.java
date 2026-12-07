package com.zhu.admin.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 从 Authorization 头里取 Bearer 令牌。大小写与多余空白都容忍，取不到返回 null。
 */
public final class BearerTokens {

    /** 会话令牌用的请求头。 */
    public static final String HEADER = "Authorization";

    private static final String PREFIX = "Bearer ";

    private BearerTokens() {
    }

    /** 取令牌明文。没有、格式不对、空白都返回 null，由调用方决定怎么拒。 */
    public static String extract(HttpServletRequest request) {
        String raw = request.getHeader(HEADER);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.length() <= PREFIX.length()
                || !trimmed.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }
        String token = trimmed.substring(PREFIX.length()).strip();
        return token.isEmpty() ? null : token;
    }
}
