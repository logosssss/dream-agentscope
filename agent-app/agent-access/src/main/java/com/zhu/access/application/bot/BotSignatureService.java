package com.zhu.access.application.bot;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 适配器 → 用户进程的请求签名校验。
 *
 * <p>签名串：{@code timestamp + "\n" + nonce + "\n" + rawBody}，算法 HMAC-SHA256，hex。
 * 时间窗 300 秒；nonce 在窗口内不能重复（进程内；多副本需换 Redis/DB）。</p>
 */
@Component
public class BotSignatureService {

    public static final String HEADER_TIMESTAMP = "X-Bot-Timestamp";
    public static final String HEADER_NONCE = "X-Bot-Nonce";
    public static final String HEADER_SIGNATURE = "X-Bot-Signature";

    private static final long WINDOW_SECONDS = 300L;
    private static final int MAX_NONCE_LENGTH = 128;

    private final LongSupplier nowMillis;
    private final Function<String, String> secretLookup;
    private final ConcurrentHashMap<String, Long> seenNonces = new ConcurrentHashMap<>();

    public BotSignatureService() {
        this(System::currentTimeMillis, BotSignatureService::envOrProperty);
    }

    /** 测试注入时钟与密钥表。 */
    BotSignatureService(LongSupplier nowMillis, Function<String, String> secretLookup) {
        this.nowMillis = nowMillis == null ? System::currentTimeMillis : nowMillis;
        this.secretLookup = secretLookup == null ? BotSignatureService::envOrProperty : secretLookup;
    }

    /**
     * @param bot        bot_registry 条目；secretRef 指向密钥（环境变量/系统属性）
     * @param timestamp  X-Bot-Timestamp（epoch 秒；兼容毫秒）
     * @param nonce      X-Bot-Nonce
     * @param signature  X-Bot-Signature（hex）
     * @param rawBody    原始 JSON 请求体
     */
    public boolean verify(
            BotRegistryEntry bot, String timestamp, String nonce, String signature, String rawBody) {
        if (bot == null || bot.secretRef() == null || bot.secretRef().isBlank()
                || timestamp == null || nonce == null || nonce.isBlank()
                || nonce.length() > MAX_NONCE_LENGTH || signature == null || signature.isBlank()
                || rawBody == null) {
            return false;
        }
        String secret = secretLookup.apply(bot.secretRef());
        if (secret == null || secret.isBlank()) {
            return false;
        }
        long nowSec = nowMillis.getAsLong() / 1000L;
        long tsSec;
        try {
            long raw = Long.parseLong(timestamp.trim());
            tsSec = raw > 10_000_000_000L ? raw / 1000L : raw;
        } catch (NumberFormatException error) {
            return false;
        }
        if (Math.abs(nowSec - tsSec) > WINDOW_SECONDS) {
            return false;
        }
        String expected = sign(secret, timestamp.trim(), nonce.trim(), rawBody);
        if (expected == null) {
            return false;
        }
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        prune(nowMillis.getAsLong());
        String nonceKey = bot.botId() + "|" + nonce.trim();
        return seenNonces.putIfAbsent(nonceKey, nowMillis.getAsLong() + WINDOW_SECONDS * 1000L) == null;
    }

    /** 生成签名（适配器侧复用同一算法）。 */
    public static String sign(String secret, String timestamp, String nonce, String rawBody) {
        if (secret == null || secret.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String canonical = timestamp + "\n" + nonce + "\n" + rawBody;
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return null;
        }
    }

    private void prune(long nowMillis) {
        if (seenNonces.size() > 10_000) {
            seenNonces.entrySet().removeIf(entry -> entry.getValue() < nowMillis);
        }
    }

    private static String envOrProperty(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String fromEnv = System.getenv(name);
        return fromEnv != null ? fromEnv : System.getProperty(name);
    }
}
