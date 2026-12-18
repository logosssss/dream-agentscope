package com.zhu.admin.api.dto.auth;

/**
 * 当前登录人。前端顶栏用它显示"谁在操作"。
 *
 * @param username           登录名
 * @param displayName        显示名
 * @param role               角色
 * @param mustChangePassword 是否要求改密
 */
public record AdminProfile(
        String username,
        String displayName,
        String role,
        boolean mustChangePassword) {
}
