package com.zhu.runtime.infrastructure.agent;

import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Nacos MCP 自动发现的缓存层。
 *
 * <p>与 Nacos Skill 同样约定：允许清单过滤；每个 MCP 独立缓存，TTL 到期后下一轮构建 Agent 懒刷新；
 * Nacos 暂时失败保留上次成功的 MCP 配置（没有缓存则跳过），明确 NOT_FOUND/下线或移出允许清单时移除；
 * 不阻断对话。返回的是以 Nacos MCP 名称为 key 的配置，运行时再由 provider 做安全 server key 与手写配置合并。
 */
public final class CachedNacosMcpServers {

    private static final Logger LOG = Logger.getLogger(CachedNacosMcpServers.class.getName());

    private final NacosMcpLoader loader;

    private final AgentRuntimeProperties properties;

    private final LongSupplier nowMillis;

    private final Object monitor = new Object();

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public CachedNacosMcpServers(NacosMcpLoader loader, AgentRuntimeProperties properties) {
        this(loader, properties, System::currentTimeMillis);
    }

    /** 仅测试注入时钟；生产用系统时钟。 */
    CachedNacosMcpServers(
            NacosMcpLoader loader, AgentRuntimeProperties properties, LongSupplier nowMillis) {
        if (loader == null) {
            throw new IllegalArgumentException("mcp loader is required");
        }
        if (properties == null) {
            throw new IllegalArgumentException("runtime properties are required");
        }
        this.loader = loader;
        this.properties = properties;
        this.nowMillis = nowMillis == null ? System::currentTimeMillis : nowMillis;
    }

    /** 返回当前允许清单内、缓存中的 MCP 配置；key 为 Nacos MCP Server 原名。 */
    public Map<String, McpServerConfig> getServers() {
        AgentRuntimeProperties.NacosRegistry config = nacosConfig();
        if (config == null || !config.isEnabled()) {
            synchronized (monitor) {
                entries.clear();
            }
            return Map.of();
        }
        List<String> names = allowedNames(config);
        if (names.isEmpty()) {
            synchronized (monitor) {
                entries.clear();
            }
            return Map.of();
        }
        long ttlMillis = Math.max(1L, config.getCacheTtlSeconds()) * 1000L;
        Map<String, McpServerConfig> result = new LinkedHashMap<>();
        synchronized (monitor) {
            Set<String> allowed = new LinkedHashSet<>(names);
            entries.keySet().removeIf(name -> !allowed.contains(name));
            long now = nowMillis.getAsLong();
            for (String name : names) {
                Entry entry = entries.get(name);
                if (entry == null || now - entry.checkedAt >= ttlMillis) {
                    entry = refresh(name, entry, now);
                    entries.put(name, entry);
                }
                if (entry.config != null) {
                    result.put(name, entry.config);
                }
            }
        }
        return Map.copyOf(result);
    }

    private Entry refresh(String name, Entry previous, long now) {
        try {
            Optional<McpServerConfig> loaded = loader.load(name);
            if (loaded != null && loaded.isPresent() && loaded.get() != null) {
                return new Entry(loaded.get(), now);
            }
            LOG.warning("nacos mcp unavailable or has no supported remote endpoint, skipped: name=" + name);
            return new Entry(null, now);
        } catch (Exception error) {
            if (previous != null && previous.config != null) {
                LOG.warning("nacos mcp refresh failed, keeping cached server: name=" + name
                        + ", cause=" + error.getClass().getSimpleName());
                // 刷新失败也记一次检查时间：下个 TTL 再重试，避免 Nacos 故障时每轮请求都阻塞并刷日志。
                return new Entry(previous.config, now);
            }
            LOG.warning("nacos mcp fetch failed, skipped: name=" + name
                    + ", cause=" + error.getClass().getSimpleName());
            return new Entry(null, now);
        }
    }

    private AgentRuntimeProperties.NacosRegistry nacosConfig() {
        AgentRuntimeProperties.Mcp mcp = properties.getMcp();
        return mcp == null ? null : mcp.getNacos();
    }

    /** 去重、去空白、保持配置顺序；不信任校验一定先于缓存调用。 */
    private static List<String> allowedNames(AgentRuntimeProperties.NacosRegistry config) {
        List<String> names = config.getNames();
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                unique.add(name.trim());
            }
        }
        return List.copyOf(unique);
    }

    private static final class Entry {
        private final McpServerConfig config;
        private final long checkedAt;

        private Entry(McpServerConfig config, long checkedAt) {
            this.config = config;
            this.checkedAt = checkedAt;
        }
    }
}
