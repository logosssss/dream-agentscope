package com.zhu.admin.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 管理员口令哈希。用 JDK 自带的 PBKDF2，不引第三方安全库。
 *
 * <p>存储格式 {@code pbkdf2$<迭代>$<盐 Base64>$<哈希 Base64>}。盐每次随机，
 * 同一口令两次哈希结果不同；比较走 {@link MessageDigest#isEqual}，不在第一位不同就返回。</p>
 */
public final class PasswordHasher {

    /** 迭代次数。调高只会变慢，写进哈希串里，旧口令仍能校验。 */
    static final int ITERATIONS = 150_000;

    /** 盐长度，字节。 */
    private static final int SALT_BYTES = 16;

    /** 哈希长度，字节。 */
    private static final int HASH_BITS = 256;

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";

    private static final String PREFIX = "pbkdf2";

    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {
    }

    /** 生成哈希串。口令为空直接拒绝，不允许空口令账号。 */
    public static String hash(String password) {
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("password is required");
        }
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] digest = derive(password, salt, ITERATIONS);
        Base64.Encoder encoder = Base64.getEncoder();
        return PREFIX + "$" + ITERATIONS + "$" + encoder.encodeToString(salt) + "$"
                + encoder.encodeToString(digest);
    }

    /**
     * 校验口令。格式不对、算法不可用、口令不符一律返回 false，不向调用方区分原因，
     * 避免把"这个账号存在但口令错了"这类信息泄漏出去。
     */
    public static boolean verify(String password, String stored) {
        if (password == null || password.isEmpty() || stored == null || stored.isBlank()) {
            return false;
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return false;
        }
        int iterations;
        byte[] salt;
        byte[] expected;
        try {
            iterations = Integer.parseInt(parts[1]);
            salt = Base64.getDecoder().decode(parts[2]);
            expected = Base64.getDecoder().decode(parts[3]);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        if (iterations <= 0 || salt.length == 0 || expected.length == 0) {
            return false;
        }
        byte[] actual = derive(password, salt, iterations);
        return MessageDigest.isEqual(expected, actual);
    }

    /** 令牌摘要：SHA-256 十六进制小写。会话表只存这个。 */
    public static String tokenDigest(String token) {
        return hex(sha256(token.getBytes(StandardCharsets.UTF_8)));
    }

    /** 生成新令牌。32 字节随机，Base64URL 无填充，便于放进 Authorization 头。 */
    public static String newToken() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException ex) {
            throw new IllegalStateException("password hashing is unavailable", ex);
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }
}
