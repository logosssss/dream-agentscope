package com.zhu.runtime.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Nacos MCP 自动发现缓存：允许清单、TTL 懒刷新、失败保留上次成功、明确缺失移除、只返回支持项。
 * 用内存 loader 替身，不连 Nacos。
 */
class CachedNacosMcpServersTest {

    private static final String MCP = "ai.sidetrip.connect/weather";

    @Test
    void fetchesAllowedMcpOnceWithinTtlAndRefreshesAfterTtl() {
        long[] now = {0L};
        LongSupplier clock = () -> now[0];
        AgentRuntimeProperties properties = properties(true, List.of(MCP), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger version = new AtomicInteger(1);
        NacosMcpLoader loader = name -> {
            calls.incrementAndGet();
            return Optional.of(config("https://demo.example.com/v" + version.get()));
        };
        CachedNacosMcpServers cache = new CachedNacosMcpServers(loader, properties, clock);

        Map<String, McpServerConfig> first = cache.getServers();
        assertThat(first).containsOnlyKeys(MCP);
        assertThat(first.get(MCP).getUrl()).isEqualTo("https://demo.example.com/v1");
        assertThat(first.get(MCP).getTransport()).isEqualTo("http");
        assertThat(first.get(MCP).isPrefixToolNames()).isTrue();
        assertThat(calls).hasValue(1);

        now[0] = 59_999L;
        version.set(2);
        assertThat(cache.getServers().get(MCP).getUrl()).isEqualTo("https://demo.example.com/v1");
        assertThat(calls).hasValue(1);

        now[0] = 60_000L;
        assertThat(cache.getServers().get(MCP).getUrl()).isEqualTo("https://demo.example.com/v2");
        assertThat(calls).hasValue(2);
    }

    @Test
    void disabledOrEmptyAllowlistNeverFetchesAndRemovesCachedServerImmediately() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(false, List.of(MCP), 60);
        AtomicInteger calls = new AtomicInteger();
        NacosMcpLoader loader = name -> {
            calls.incrementAndGet();
            return Optional.of(config("https://demo.example.com/mcp"));
        };
        CachedNacosMcpServers cache = new CachedNacosMcpServers(loader, properties, () -> now[0]);

        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(0);

        AgentRuntimeProperties.NacosRegistry nacos = properties.getMcp().getNacos();
        nacos.setEnabled(true);
        nacos.setNames(List.of());
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(0);

        nacos.setNames(List.of(MCP));
        assertThat(cache.getServers()).hasSize(1);
        assertThat(calls).hasValue(1);

        // 从允许清单移除：不用等 TTL，下一轮立即不可见，且不会再拉取。
        nacos.setNames(List.of());
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(1);

        nacos.setEnabled(false);
        nacos.setNames(List.of(MCP));
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test
    void transientFailureKeepsLastKnownGoodAndBacksOffByTtl() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(MCP), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> mode = new AtomicReference<>("ok");
        NacosMcpLoader loader = name -> {
            calls.incrementAndGet();
            if ("fail".equals(mode.get())) {
                throw new IllegalStateException("nacos down");
            }
            return Optional.of(config("https://demo.example.com/mcp"));
        };
        CachedNacosMcpServers cache = new CachedNacosMcpServers(loader, properties, () -> now[0]);

        assertThat(cache.getServers()).hasSize(1);
        mode.set("fail");
        now[0] = 60_000L;
        assertThat(cache.getServers()).containsOnlyKeys(MCP);
        assertThat(calls).hasValue(2);

        now[0] = 119_999L;
        assertThat(cache.getServers()).hasSize(1);
        assertThat(calls).hasValue(2);

        mode.set("ok");
        now[0] = 120_000L;
        assertThat(cache.getServers()).hasSize(1);
        assertThat(calls).hasValue(3);
    }

    @Test
    void firstFetchFailureReturnsEmptyAndRecoversAfterTtl() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(MCP), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> mode = new AtomicReference<>("fail");
        NacosMcpLoader loader = name -> {
            calls.incrementAndGet();
            if ("fail".equals(mode.get())) {
                throw new IllegalStateException("nacos down");
            }
            return Optional.of(config("https://demo.example.com/mcp"));
        };
        CachedNacosMcpServers cache = new CachedNacosMcpServers(loader, properties, () -> now[0]);

        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(1);
        now[0] = 30_000L;
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(1);

        mode.set("ok");
        now[0] = 60_000L;
        assertThat(cache.getServers()).hasSize(1);
        assertThat(calls).hasValue(2);
    }

    @Test
    void explicitMissingRemovesCachedServerInsteadOfServingStaleDefinition() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(MCP), 60);
        AtomicReference<Boolean> present = new AtomicReference<>(true);
        AtomicInteger calls = new AtomicInteger();
        NacosMcpLoader loader = name -> {
            calls.incrementAndGet();
            return present.get() ? Optional.of(config("https://demo.example.com/mcp")) : Optional.empty();
        };
        CachedNacosMcpServers cache = new CachedNacosMcpServers(loader, properties, () -> now[0]);

        assertThat(cache.getServers()).hasSize(1);
        present.set(false);
        now[0] = 60_000L;
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(2);
        now[0] = 90_000L;
        assertThat(cache.getServers()).isEmpty();
        assertThat(calls).hasValue(2);
        present.set(true);
        now[0] = 120_000L;
        assertThat(cache.getServers()).hasSize(1);
        assertThat(calls).hasValue(3);
    }

    private static AgentRuntimeProperties properties(boolean enabled, List<String> names, long ttlSeconds) {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        AgentRuntimeProperties.NacosRegistry nacos = properties.getMcp().getNacos();
        nacos.setEnabled(enabled);
        nacos.setNames(names);
        nacos.setCacheTtlSeconds(ttlSeconds);
        return properties;
    }

    private static McpServerConfig config(String url) {
        McpServerConfig config = new McpServerConfig();
        config.setTransport("http");
        config.setUrl(url);
        config.setRequired(false);
        config.setPrefixToolNames(true);
        return config;
    }
}
