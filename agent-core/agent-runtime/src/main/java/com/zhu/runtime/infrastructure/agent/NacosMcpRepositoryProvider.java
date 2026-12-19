package com.zhu.runtime.infrastructure.agent;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.ai.model.mcp.McpServerDetailInfo;
import com.alibaba.nacos.api.exception.NacosException;
import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.harness.agent.tools.McpServerConfig;
import io.agentscope.harness.agent.tools.ToolsConfig;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Nacos MCP 自动发现（只给 companion 使用）。
 *
 * <p>Nacos MCP 管理是定义/端点来源；配置只维护允许清单：
 * {@code agentscope.runtime.mcp.nacos.enabled/names/cache-ttl-seconds}。原有
 * {@code agentscope.runtime.mcp.servers} 手写项完全保留，同名 server key 以手写项优先。
 * 复用 {@code agentscope.nacos.*} 连接；只自动接远程 MCP（streamable HTTP / SSE），
 * 不自动启动本地 stdio/npm/docker；拉取失败或未发布时只跳过该 MCP，不影响对话。
 */
@Component
public class NacosMcpRepositoryProvider implements DisposableBean {

    private static final Logger LOG = Logger.getLogger(NacosMcpRepositoryProvider.class.getName());

    private static final String REQUEST_TIMEOUT_MS = "3000";

    private final AgentRuntimeProperties properties;

    private final CachedNacosMcpServers cache;

    private final AiService aiService;

    private final AtomicBoolean unavailableWarned = new AtomicBoolean();

    public NacosMcpRepositoryProvider(
            AgentRuntimeProperties properties,
            @Value("${agentscope.nacos.server-addr:}") String serverAddr,
            @Value("${agentscope.nacos.namespace:}") String namespace,
            @Value("${agentscope.nacos.username:}") String username,
            @Value("${agentscope.nacos.password:}") String password) {
        this.properties = properties;
        AiService created = null;
        if (serverAddr != null && !serverAddr.isBlank()) {
            try {
                Properties clientProps = new Properties();
                clientProps.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddr.trim());
                clientProps.setProperty(PropertyKeyConst.CONFIG_REQUEST_TIMEOUT, REQUEST_TIMEOUT_MS);
                if (namespace != null && !namespace.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.NAMESPACE, namespace.trim());
                }
                if (username != null && !username.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.USERNAME, username);
                }
                if (password != null && !password.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.PASSWORD, password);
                }
                created = AiFactory.createAiService(clientProps);
            } catch (Exception error) {
                LOG.warning("nacos mcp client was not started: " + error.getClass().getSimpleName());
                shutdownQuietly(created);
                created = null;
            }
        }
        this.aiService = created;
        AiService finalAi = created;
        NacosMcpLoader loader = name -> loadFrom(finalAi, name);
        this.cache = new CachedNacosMcpServers(loader, properties);
    }

    /**
     * 把手写 ToolsConfig 与 Nacos 允许清单里的 MCP 合并；手写 servers 中的同名 key 优先。
     * 配置关闭、清单为空、Nacos 客户端不可用或当前没有可用 Nacos MCP 时原样返回手写配置（可为 null）。
     */
    public ToolsConfig mergeInto(ToolsConfig manual) {
        AgentRuntimeProperties.NacosRegistry config = nacosConfig();
        if (config == null || !config.isEnabled() || config.getNames() == null || config.getNames().isEmpty()) {
            return manual;
        }
        if (aiService == null) {
            if (unavailableWarned.compareAndSet(false, true)) {
                LOG.warning("nacos mcp is enabled but client is unavailable; nacos mcp servers skipped");
            }
            return manual;
        }
        Map<String, McpServerConfig> discovered = cache.getServers();
        if (discovered.isEmpty()) {
            return manual;
        }
        Map<String, McpServerConfig> manualServers =
                manual != null && manual.getMcpServers() != null ? manual.getMcpServers() : Map.of();
        Map<String, McpServerConfig> merged = new LinkedHashMap<>(manualServers);
        boolean added = false;
        for (Map.Entry<String, McpServerConfig> entry : discovered.entrySet()) {
            String key = serverKey(entry.getKey());
            if (manualServers.containsKey(key)) {
                // 手写 servers 已占用这个 server key：显式配置优先。
                continue;
            }
            if (merged.containsKey(key)) {
                // 两个 Nacos MCP 名称清洗后撞键：后一个加名称哈希区分，不覆盖已有项。
                key = key + "_" + shortHash(entry.getKey());
                if (merged.containsKey(key)) {
                    continue;
                }
            }
            merged.put(key, entry.getValue());
            added = true;
        }
        if (!added) {
            return manual;
        }
        if (manual == null) {
            ToolsConfig created = new ToolsConfig();
            created.setMcpServers(merged);
            return created;
        }
        manual.setMcpServers(merged);
        return manual;
    }

    /** 配置启用、允许清单非空且 Nacos 客户端可用。 */
    public boolean active() {
        AgentRuntimeProperties.NacosRegistry config = nacosConfig();
        return config != null
                && config.isEnabled()
                && config.getNames() != null
                && !config.getNames().isEmpty()
                && aiService != null;
    }

    /**
     * Nacos MCP 名称可含点/斜杠（如 ai.sidetrip.connect/weather）；转成运行时安全、稳定的 server key，
     * 默认作为工具名前缀的一部分。超长时截断 + 名称哈希，避免两个名称映射到同一个 key。
     */
    static String serverKey(String nacosName) {
        String raw = nacosName == null ? "" : nacosName.trim();
        String safe = raw.replaceAll("[^A-Za-z0-9_-]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        if (safe.isEmpty()) {
            safe = "nacos_mcp";
        }
        if (safe.length() > 40) {
            safe = safe.substring(0, 31);
            safe = safe + "_" + shortHash(raw);
        }
        return safe;
    }

    private static String shortHash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception error) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static Optional<McpServerConfig> loadFrom(AiService ai, String name) throws Exception {
        if (ai == null) {
            throw new IllegalStateException("nacos mcp client unavailable");
        }
        try {
            McpServerDetailInfo detail = ai.mcp().getMcpServer(name);
            return NacosMcpServerMapper.toConfig(detail);
        } catch (NacosException error) {
            if (error.getErrCode() == NacosException.NOT_FOUND) {
                return Optional.empty();
            }
            throw error;
        }
    }

    private AgentRuntimeProperties.NacosRegistry nacosConfig() {
        AgentRuntimeProperties.Mcp mcp = properties == null ? null : properties.getMcp();
        return mcp == null ? null : mcp.getNacos();
    }

    @Override
    public void destroy() {
        shutdownQuietly(aiService);
    }

    private static void shutdownQuietly(AiService ai) {
        if (ai == null) {
            return;
        }
        try {
            ai.shutdown();
        } catch (Exception error) {
            LOG.warning("nacos mcp client shutdown failed");
        }
    }
}
