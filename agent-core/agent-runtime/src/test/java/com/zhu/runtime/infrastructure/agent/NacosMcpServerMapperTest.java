package com.zhu.runtime.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.alibaba.nacos.api.ai.model.mcp.FrontEndpointConfig;
import com.alibaba.nacos.api.ai.model.mcp.McpEndpointInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerDetailInfo;
import com.alibaba.nacos.api.ai.model.mcp.McpServerRemoteServiceConfig;
import com.alibaba.nacos.api.ai.model.mcp.registry.KeyValueInput;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Nacos MCP 定义到 Harness 配置的映射：远程 http/sse、端点优先级、header、stdio 跳过。 */
class NacosMcpServerMapperTest {

    @Test
    void mapsResolvedFrontendEndpointToStreamableHttpConfig() {
        McpServerDetailInfo detail = detail("mcp-streamable", true, "active");
        McpEndpointInfo endpoint = new McpEndpointInfo();
        endpoint.setProtocol("https");
        endpoint.setAddress("demo-weather.sidetrip.ai");
        endpoint.setPort(443);
        endpoint.setPath("/mcp");
        detail.setFrontendEndpoints(List.of(endpoint));

        Optional<McpServerConfig> result = NacosMcpServerMapper.toConfig(detail);

        assertThat(result).isPresent();
        McpServerConfig config = result.get();
        assertThat(config.getTransport()).isEqualTo("http");
        assertThat(config.getUrl()).isEqualTo("https://demo-weather.sidetrip.ai/mcp");
        assertThat(config.isRequired()).isFalse();
        assertThat(config.isPrefixToolNames()).isTrue();
    }

    @Test
    void mapsSseAndNonDefaultPort() {
        McpServerDetailInfo detail = detail("mcp-sse", true, "active");
        McpEndpointInfo endpoint = new McpEndpointInfo();
        endpoint.setProtocol("https");
        endpoint.setAddress("mcp.example.com");
        endpoint.setPort(8443);
        endpoint.setPath("/sse");
        detail.setFrontendEndpoints(List.of(endpoint));

        McpServerConfig config = NacosMcpServerMapper.toConfig(
                detail, key -> "MCP_TOKEN".equals(key) ? "secret-value" : null).orElseThrow();

        assertThat(config.getTransport()).isEqualTo("sse");
        assertThat(config.getUrl()).isEqualTo("https://mcp.example.com:8443/sse");
    }

    @Test
    void fallsBackToRemoteFrontEndpointConfigAndPassesHeaders() {
        McpServerDetailInfo detail = detail("mcp-streamable", true, "active");
        detail.setFrontendEndpoints(List.of());
        detail.setBackendEndpoints(List.of());
        McpServerRemoteServiceConfig remote = new McpServerRemoteServiceConfig();
        remote.setExportPath("/mcp");
        FrontEndpointConfig front = new FrontEndpointConfig();
        front.setType("streamable-http");
        front.setProtocol("https");
        front.setEndpointData("mcp.example.com:443");
        front.setPath("/mcp");
        KeyValueInput header = new KeyValueInput();
        header.setName("Authorization");
        header.setValue("Bearer ${MCP_TOKEN}");
        front.setHeaders(List.of(header));
        remote.setFrontEndpointConfigList(List.of(front));
        detail.setRemoteServerConfig(remote);

        McpServerConfig config = NacosMcpServerMapper.toConfig(
                detail, key -> "MCP_TOKEN".equals(key) ? "secret-value" : null).orElseThrow();

        assertThat(config.getTransport()).isEqualTo("http");
        assertThat(config.getUrl()).isEqualTo("https://mcp.example.com/mcp");
        assertThat(config.getHeaders()).containsEntry("Authorization", "Bearer secret-value");
    }

    @Test
    void localStdioPackageWithoutRemoteEndpointIsSkipped() {
        McpServerDetailInfo detail = detail("stdio", true, "active");
        detail.setFrontendEndpoints(List.of());
        detail.setBackendEndpoints(List.of());
        McpServerRemoteServiceConfig remote = new McpServerRemoteServiceConfig();
        FrontEndpointConfig front = new FrontEndpointConfig();
        front.setType("stdio");
        remote.setFrontEndpointConfigList(List.of(front));
        detail.setRemoteServerConfig(remote);

        assertThat(NacosMcpServerMapper.toConfig(detail)).isEmpty();
    }

    @Test
    void disabledOrOfflineDefinitionIsSkipped() {
        McpServerDetailInfo disabled = detail("mcp-streamable", false, "active");
        McpEndpointInfo endpoint = new McpEndpointInfo();
        endpoint.setProtocol("https");
        endpoint.setAddress("mcp.example.com");
        endpoint.setPort(443);
        endpoint.setPath("/mcp");
        disabled.setFrontendEndpoints(List.of(endpoint));
        assertThat(NacosMcpServerMapper.toConfig(disabled)).isEmpty();

        McpServerDetailInfo inactive = detail("mcp-streamable", true, "inactive");
        inactive.setFrontendEndpoints(List.of(endpoint));
        assertThat(NacosMcpServerMapper.toConfig(inactive)).isEmpty();
        assertThat(NacosMcpServerMapper.toConfig(null)).isEmpty();
    }

    private static McpServerDetailInfo detail(String protocol, boolean enabled, String status) {
        McpServerDetailInfo detail = new McpServerDetailInfo();
        detail.setProtocol(protocol);
        detail.setFrontProtocol(protocol);
        detail.setEnabled(enabled);
        detail.setStatus(status);
        return detail;
    }
}
