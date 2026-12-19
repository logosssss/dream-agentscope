package com.zhu.runtime.infrastructure.agent;

import com.alibaba.nacos.api.ai.model.mcp.FrontEndpointConfig;
import com.alibaba.nacos.api.ai.model.mcp.McpEndpointInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerDetailInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerRemoteServiceConfig;
import com.alibaba.nacos.api.ai.model.mcp.registry.KeyValueInput;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Nacos MCP Server 定义 → AgentScope Harness {@link McpServerConfig}。
 *
 * <p>一期只自动接远程 MCP（streamable HTTP / SSE）；本地 stdio、npm/docker 包型不自动启动。
 * 优先使用 Nacos 解析好的前端端点（frontendEndpoints），没有时退回 remoteServerConfig 的
 * frontEndpointConfigList；协议 type=streamable-http 映射我们运行时的 transport=http，
 * type=sse 映射 transport=sse。Nacos 来源默认带 server 前缀工具名，避免和内置工具重名。
 */
final class NacosMcpServerMapper {

    private NacosMcpServerMapper() {
    }

    static Optional<McpServerConfig> toConfig(McpServerDetailInfo detail) {
        return toConfig(detail, McpToolsConfigFactory::lookupEnv);
    }

    /**
     * @param envLookup ${ENV} 展开函数（可注入单测）；Nacos 定义里的 url/headers 同样支持环境变量占位，
     *                  这样 Nacos 中只保存占位符、真正的 Key 留在运行环境。
     */
    static Optional<McpServerConfig> toConfig(
            McpServerDetailInfo detail, UnaryOperator<String> envLookup) {
        UnaryOperator<String> lookup = envLookup == null ? McpToolsConfigFactory::lookupEnv : envLookup;
        if (detail == null || !detail.isEnabled()) {
            return Optional.empty();
        }
        String status = detail.getStatus();
        if (status != null && !status.isBlank() && !"active".equalsIgnoreCase(status.trim())) {
            return Optional.empty();
        }
        String protocolHint = firstNonBlank(detail.getFrontProtocol(), detail.getProtocol());
        McpServerRemoteServiceConfig remote = detail.getRemoteServerConfig();
        Map<String, String> configHeaders = new LinkedHashMap<>();
        if (remote != null && remote.getFrontEndpointConfigList() != null) {
            for (FrontEndpointConfig item : remote.getFrontEndpointConfigList()) {
                configHeaders.putAll(headers(item.getHeaders()));
            }
        }

        // 1) Nacos 解析好的前端端点（网关/路由/服务发现解析结果都在这里）
        Optional<Resolved> resolved = fromEndpoints(detail.getFrontendEndpoints(), protocolHint);
        // 2) 退到后端端点（没有独立前端网关时）
        if (resolved.isEmpty()) {
            resolved = fromEndpoints(detail.getBackendEndpoints(), protocolHint);
        }
        // 3) 最后才用定义里的 frontEndpointConfigList 原始配置
        if (resolved.isEmpty() && remote != null && remote.getFrontEndpointConfigList() != null) {
            for (FrontEndpointConfig item : remote.getFrontEndpointConfigList()) {
                String transport = transportOf(item.getType(), protocolHint);
                Object endpointData = item.getEndpointData();
                String url = urlOf(
                        item.getProtocol(),
                        endpointData == null ? null : String.valueOf(endpointData),
                        item.getPath());
                if (transport != null && url != null) {
                    resolved = Optional.of(new Resolved(
                            transport,
                            url,
                            mergeHeaders(configHeaders, headers(item.getHeaders()))));
                    break;
                }
            }
        }
        if (resolved.isEmpty()) {
            return Optional.empty();
        }
        Resolved chosen = resolved.get();
        if (chosen.transport == null || chosen.url == null || chosen.url.isBlank()) {
            return Optional.empty();
        }
        McpServerConfig config = new McpServerConfig();
        config.setTransport(chosen.transport);
        config.setUrl(McpToolsConfigFactory.resolve(chosen.url, lookup));
        Map<String, String> headers = mergeHeaders(configHeaders, chosen.headers);
        if (!headers.isEmpty()) {
            Map<String, String> resolvedHeaders = new LinkedHashMap<>();
            for (Map.Entry<String, String> header : headers.entrySet()) {
                resolvedHeaders.put(header.getKey(), McpToolsConfigFactory.resolve(header.getValue(), lookup));
            }
            config.setHeaders(resolvedHeaders);
        }
        // 自动发现的一律软失败、默认加 server 前缀；手写 servers 仍由 McpToolsConfigFactory 自己决定。
        config.setRequired(false);
        config.setPrefixToolNames(true);
        return Optional.of(config);
    }

    private static Optional<Resolved> fromEndpoints(List<McpEndpointInfo> endpoints, String protocolHint) {
        if (endpoints == null || endpoints.isEmpty()) {
            return Optional.empty();
        }
        for (McpEndpointInfo endpoint : endpoints) {
            if (endpoint == null) {
                continue;
            }
            // McpEndpointInfo.protocol 是 https/http 这类 URL scheme；MCP 传输类型看 Nacos 的 protocol 字段。
            String transport = transportOf(null, protocolHint);
            String url = urlOf(endpoint.getProtocol(), endpoint.getAddress(), endpoint.getPort(), endpoint.getPath());
            if (transport != null && url != null) {
                return Optional.of(new Resolved(transport, url, headers(endpoint.getHeaders())));
            }
        }
        return Optional.empty();
    }

    /** type 可能是 streamable-http / sse / stdio；protocol 可能是 mcp-streamable / mcp-sse。 */
    private static String transportOf(String type, String protocolHint) {
        String hint = ((type == null ? "" : type) + " " + (protocolHint == null ? "" : protocolHint))
                .toLowerCase();
        if (hint.contains("sse")) {
            return "sse";
        }
        if (hint.contains("stream") || hint.contains("http")) {
            return "http";
        }
        return null;
    }

    private static String urlOf(String scheme, String address, String path) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String trimmed = address.trim();
        String base;
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            base = trimmed;
        } else {
            String s = scheme == null || scheme.isBlank() ? "https" : scheme.trim().toLowerCase();
            if (!"http".equals(s) && !"https".equals(s)) {
                s = "https";
            }
            if ("https".equals(s) && trimmed.endsWith(":443")) {
                trimmed = trimmed.substring(0, trimmed.length() - 4);
            } else if ("http".equals(s) && trimmed.endsWith(":80")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
            base = s + "://" + trimmed;
        }
        return appendPath(base, path);
    }

    private static String urlOf(String scheme, String address, int port, String path) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String trimmed = address.trim();
        String base;
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            base = trimmed;
        } else {
            String s = scheme == null || scheme.isBlank() ? "https" : scheme.trim().toLowerCase();
            if (!"http".equals(s) && !"https".equals(s)) {
                s = "https";
            }
            boolean defaultPort = ("https".equals(s) && port == 443) || ("http".equals(s) && port == 80);
            base = s + "://" + trimmed + (port > 0 && !defaultPort ? ":" + port : "");
        }
        return appendPath(base, path);
    }

    private static String appendPath(String base, String path) {
        if (path == null || path.isBlank()) {
            return base;
        }
        String p = path.trim();
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        if (base.endsWith("/") && p.startsWith("/")) {
            return base.substring(0, base.length() - 1) + p;
        }
        return base + p;
    }

    private static Map<String, String> headers(List<KeyValueInput> headers) {
        if (headers == null || headers.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (KeyValueInput header : headers) {
            if (header != null && header.getName() != null && !header.getName().isBlank()
                    && header.getValue() != null) {
                out.put(header.getName(), header.getValue());
            }
        }
        return out;
    }

    private static Map<String, String> mergeHeaders(Map<String, String> base, Map<String, String> override) {
        if ((base == null || base.isEmpty()) && (override == null || override.isEmpty())) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        if (base != null) {
            out.putAll(base);
        }
        if (override != null) {
            out.putAll(override);
        }
        return out;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static final class Resolved {
        private final String transport;
        private final String url;
        private final Map<String, String> headers;

        private Resolved(String transport, String url, Map<String, String> headers) {
            this.transport = transport;
            this.url = url;
            this.headers = headers == null ? Map.of() : headers;
        }
    }
}
