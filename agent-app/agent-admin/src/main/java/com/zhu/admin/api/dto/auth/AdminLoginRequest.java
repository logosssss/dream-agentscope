package com.zhu.admin.api.dto.auth;

/**
 * 登录入参。口令不落日志，也不进审计正文。
 *
 * @param username 登录名
 * @param password 明文口令，只在内存里校验
 */
public record AdminLoginRequest(String username, String password) {
}
