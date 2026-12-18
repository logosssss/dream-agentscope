package com.zhu.admin.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 口令哈希与会话令牌摘要。锁定三件事：同口令两次哈希不同、校验能过、错误口令与坏格式不过。
 */
class PasswordHasherTest {

    @Test
    void hashesAreSaltedAndVerifiable() {
        String first = PasswordHasher.hash("Admin#2026-pass");
        String second = PasswordHasher.hash("Admin#2026-pass");

        assertThat(first).startsWith("pbkdf2$");
        assertThat(first).isNotEqualTo(second);
        assertThat(PasswordHasher.verify("Admin#2026-pass", first)).isTrue();
        assertThat(PasswordHasher.verify("Admin#2026-pass", second)).isTrue();
    }

    @Test
    void rejectsWrongPasswordAndBrokenStoredValue() {
        String stored = PasswordHasher.hash("Admin#2026-pass");

        assertThat(PasswordHasher.verify("wrong", stored)).isFalse();
        assertThat(PasswordHasher.verify("", stored)).isFalse();
        assertThat(PasswordHasher.verify("Admin#2026-pass", "")).isFalse();
        assertThat(PasswordHasher.verify("Admin#2026-pass", "plain-text")).isFalse();
        assertThat(PasswordHasher.verify("Admin#2026-pass", "pbkdf2$0$AA$BB")).isFalse();
    }

    @Test
    void tokenDigestIsStableAndNotTheToken() {
        String token = PasswordHasher.newToken();

        assertThat(token).doesNotContain("=");
        assertThat(PasswordHasher.tokenDigest(token)).hasSize(64);
        assertThat(PasswordHasher.tokenDigest(token)).isEqualTo(PasswordHasher.tokenDigest(token));
        assertThat(PasswordHasher.tokenDigest(token)).isNotEqualTo(token);
    }
}
