package com.zhu.access.application.bot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class BotSignatureServiceTest {

    private static final BotRegistryEntry BOT =
            new BotRegistryEntry("wecom-test", "t1", "wecom", "企微测试", true, "TEST_SECRET");

    @Test
    void validSignaturePassesAndReplayIsRejected() {
        AtomicLong now = new AtomicLong(1_800_000_000_000L);
        BotSignatureService service = new BotSignatureService(now::get, ref -> Map.of("TEST_SECRET", "s3cret").get(ref));
        String timestamp = "1800000000";
        String nonce = "n-1";
        String body = "{\"botId\":\"wecom-test\",\"text\":\"hi\"}";
        String signature = BotSignatureService.sign("s3cret", timestamp, nonce, body);

        assertThat(service.verify(BOT, timestamp, nonce, signature, body)).isTrue();
        // 同一 nonce 二次提交必须拒绝（防重放）
        assertThat(service.verify(BOT, timestamp, nonce, signature, body)).isFalse();
    }

    @Test
    void tamperedBodyWrongSecretOrStaleTimestampIsRejected() {
        AtomicLong now = new AtomicLong(1_800_000_000_000L);
        BotSignatureService service = new BotSignatureService(now::get, ref -> Map.of("TEST_SECRET", "s3cret").get(ref));
        String timestamp = "1800000000";
        String body = "{\"text\":\"hi\"}";
        String signature = BotSignatureService.sign("s3cret", timestamp, "n-1", body);

        assertThat(service.verify(BOT, timestamp, "n-1", signature, body + " ")).isFalse();
        assertThat(service.verify(BOT, timestamp, "n-2", signature, body)).isFalse();
        assertThat(service.verify(BOT, "1700000000", "n-3",
                BotSignatureService.sign("s3cret", "1700000000", "n-3", body), body)).isFalse();
        assertThat(service.verify(BOT, timestamp, "n-4", "not-a-signature", body)).isFalse();
        assertThat(service.verify(null, timestamp, "n-5", signature, body)).isFalse();
    }

    @Test
    void missingSecretFailsClosed() {
        BotSignatureService service = new BotSignatureService(() -> 1_800_000_000_000L, ref -> null);
        String body = "{}";
        String signature = BotSignatureService.sign("s3cret", "1800000000", "n-1", body);
        assertThat(service.verify(BOT, "1800000000", "n-1", signature, body)).isFalse();
    }
}
