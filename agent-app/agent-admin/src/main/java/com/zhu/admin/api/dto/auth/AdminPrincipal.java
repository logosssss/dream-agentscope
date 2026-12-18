package com.zhu.admin.api.dto.auth;

/**
 * 已登录的管理员身份。过滤器解析会话后放进请求属性，供后面的鉴权与审计使用。
 *
 * @param userId      admin_user.id
 * @param username    登录名
 * @param displayName 显示名
 * @param role        SUPER_ADMIN / ADMIN / VIEWER
 */
public record AdminPrincipal(long userId, String username, String displayName, String role) {

    /** 请求属性名。写在过滤器，读在调用方令牌过滤器与审计钩子。 */
    public static final String ATTRIBUTE = "com.zhu.admin.principal";
}
