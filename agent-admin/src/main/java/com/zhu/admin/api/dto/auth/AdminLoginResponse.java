package com.zhu.admin.api.dto.auth;

/**
 * 登录响应。令牌只在这里出现一次，前端自己保存，服务端只留摘要。
 *
 * @param token              会话令牌。放 Authorization: Bearer 里
 * @param expiresAt          过期时间，ISO 本地时间（UTC）
 * @param username           登录名
 * @param displayName        显示名
 * @param role               SUPER_ADMIN / ADMIN / VIEWER
 * @param mustChangePassword 是否要求首次登录后改密
 */
public record AdminLoginResponse(
        String token,
        String expiresAt,
        String username,
        String displayName,
        String role,
        boolean mustChangePassword) {
}
