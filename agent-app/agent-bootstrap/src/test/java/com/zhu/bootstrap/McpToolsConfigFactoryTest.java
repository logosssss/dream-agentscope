package com.zhu.bootstrap;

import com.zhu.product.companion.binding.CompanionResidentAgentBinding;
import com.zhu.runtime.config.AgentRuntimeProperties;
import com.zhu.runtime.infrastructure.agent.HarnessAgentFactory;
import com.zhu.runtime.infrastructure.agent.McpToolsConfigFactory;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.tools.McpConnectionException;
import io.agentscope.harness.agent.tools.McpServerConfig;
import io.agentscope.harness.agent.tools.McpServerRegistrar;
import io.agentscope.harness.agent.tools.ToolsConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * MCP 落地 ②：空清单不装配；占位展开；required 硬/软失败；companion 源码接线、echo 不挂。
 * 不连真实 MCP 进程或外网。
 */
class McpToolsConfigFactoryTest {

    /** 空 servers 返回 null，调用方不得设 toolsConfig。 */
    @Test
    void emptyServersYieldsNullToolsConfig() {
        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        assertThat(McpToolsConfigFactory.createOrNull(mcp)).isNull();
        assertThat(McpToolsConfigFactory.createOrNull(null)).isNull();
    }

    /** 绑定字段映射到框架配置，且 {@code ${ENV}} 按 lookup 展开。 */
    @Test
    void mapsFieldsAndResolvesPlaceholders() {
        AgentRuntimeProperties.Server server = new AgentRuntimeProperties.Server();
        server.setTransport("stdio");
        server.setCommand("${MCP_CMD}");
        server.setArgs(java.util.List.of("-y", "${MCP_PKG}"));
        server.setEnv(Map.of("TOKEN", "prefix-${MCP_TOKEN}-suffix"));
        server.setUrl("https://example/${MCP_PATH}");
        server.setRequired(true);
        server.setPrefixToolNames(true);

        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        mcp.setServers(Map.of("demo", server));

        // 注入假环境，不读真实 getenv。
        UnaryOperator<String> env = key -> switch (key) {
            case "MCP_CMD" -> "npx";
            case "MCP_PKG" -> "@scope/pkg";
            case "MCP_TOKEN" -> "secret";
            case "MCP_PATH" -> "mcp";
            default -> null;
        };
        Map<String, McpServerConfig> resolved = McpToolsConfigFactory.toServers(mcp, env);
        assertThat(resolved).containsOnlyKeys("demo");
        McpServerConfig cfg = resolved.get("demo");
        assertThat(cfg.getTransport()).isEqualTo("stdio");
        assertThat(cfg.getCommand()).isEqualTo("npx");
        assertThat(cfg.getArgs()).containsExactly("-y", "@scope/pkg");
        assertThat(cfg.getEnv()).containsEntry("TOKEN", "prefix-secret-suffix");
        assertThat(cfg.getUrl()).isEqualTo("https://example/mcp");
        assertThat(cfg.isRequired()).isTrue();
        assertThat(cfg.isPrefixToolNames()).isTrue();

        // 组装也走同一份假环境：占位符解析不到时 stdio server 会被跳过，返回 null。
        ToolsConfig tools = McpToolsConfigFactory.createOrNull(mcp, env);
        assertThat(tools).isNotNull();
        assertThat(tools.getMcpServers()).containsOnlyKeys("demo");
    }

    /** 缺省占位按空串，避免把未替换的 ${} 交给子进程。 */
    @Test
    void missingEnvBecomesEmpty() {
        AgentRuntimeProperties.Server server = new AgentRuntimeProperties.Server();
        server.setTransport("sse");
        server.setUrl("https://x/${MISSING_TOKEN}");
        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        mcp.setServers(Map.of("s", server));

        McpServerConfig cfg = McpToolsConfigFactory.toServers(mcp, key -> null).get("s");
        assertThat(cfg.getUrl()).isEqualTo("https://x/");
    }

    /**
     * 可选 stdio server 的命令是带路径的本机文件但不存在/不可执行（例如 Linux 路径在 Windows 本机）时，
     * 工厂直接跳过它，避免每轮创建 Agent 都尝试启动子进程报 CreateProcess；
     * required=true 保留框架硬失败语义；裸命令（npx 等）交给框架按 PATH 处理，不提前跳过。
     */
    @Test
    void skipsOptionalStdioServerWhosePathCommandIsNotOnThisHost() {
        AgentRuntimeProperties.Server github = new AgentRuntimeProperties.Server();
        github.setTransport("stdio");
        github.setCommand("/definitely-not-existing-mcp-dir/github-mcp-server");
        github.setRequired(false);
        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        mcp.setServers(Map.of("github", github));

        assertThat(McpToolsConfigFactory.createOrNull(mcp, key -> null)).isNull();

        github.setRequired(true);
        assertThat(McpToolsConfigFactory.createOrNull(mcp, key -> null)).isNotNull();

        AgentRuntimeProperties.Server bare = new AgentRuntimeProperties.Server();
        bare.setTransport("stdio");
        bare.setCommand("npx-not-yet-on-path");
        bare.setRequired(false);
        mcp.setServers(Map.of("bare", bare));
        assertThat(McpToolsConfigFactory.createOrNull(mcp, key -> null)).isNotNull();
    }

    /**
     * 框架 required 语义：非法 transport 时 soft 不抛、hard 抛 {@link McpConnectionException}。
     * 不启动真实 MCP。
     */
    @Test
    void requiredSemanticsViaRegistrar() {
        Toolkit toolkit = new Toolkit();
        McpServerConfig soft = new McpServerConfig();
        soft.setTransport("not-a-real-transport");
        soft.setRequired(false);
        assertThatCode(() -> McpServerRegistrar.register(toolkit, Map.of("soft", soft)))
                .doesNotThrowAnyException();

        McpServerConfig hard = new McpServerConfig();
        hard.setTransport("not-a-real-transport");
        hard.setRequired(true);
        assertThatThrownBy(() -> McpServerRegistrar.register(new Toolkit(), Map.of("hard", hard)))
                .isInstanceOf(McpConnectionException.class);
    }

    /** companion 源码须接线；echo 方法体不得出现 toolsConfig / MCP 工厂。 */
    @Test
    void companionWiresMcpEchoDoesNot() throws Exception {
        String companion = readModuleSource("agent-products/agent-product-companion",
                "com", "zhu", "product", "companion", "binding", "CompanionResidentAgentBinding.java");
        String factory = readModuleSource("agent-core/agent-runtime",
                "com", "zhu", "runtime", "infrastructure", "agent", "HarnessAgentFactory.java");
        int echoStart = factory.indexOf("public void customizeEcho");
        assertThat(echoStart).isGreaterThanOrEqualTo(0);
        String echo = factory.substring(echoStart);
        assertThat(companion)
                .as("companion Binding 须装配 MCP")
                .contains("McpToolsConfigFactory.createOrNull")
                .contains("toolsConfig(")
                .contains("mcpServerRegistrationListener");
        assertThat(echo)
                .as("customizeEcho 不得挂 MCP")
                .doesNotContain("McpToolsConfigFactory")
                .doesNotContain("toolsConfig(")
                .doesNotContain("mcpServerRegistrationListener");
        assertThat(CompanionResidentAgentBinding.SUBAGENT_PROBE_NAME).isEqualTo("subagent-probe");
    }

    private static String readModuleSource(String moduleRelative, String... parts) throws Exception {
        Path path = Path.of("../..").resolve(moduleRelative).resolve("src").resolve("main").resolve("java");
        for (String part : parts) {
            path = path.resolve(part);
        }
        path = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            path = Path.of(moduleRelative).resolve("src").resolve("main").resolve("java");
            for (String part : parts) {
                path = path.resolve(part);
            }
            path = path.toAbsolutePath().normalize();
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** 工厂 toServers 跳过空白名与 null 项。 */
    @Test
    void skipsBlankNames() {
        Map<String, AgentRuntimeProperties.Server> raw = new LinkedHashMap<>();
        raw.put(" ", new AgentRuntimeProperties.Server());
        raw.put("ok", new AgentRuntimeProperties.Server());
        raw.put("gone", null);
        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        mcp.setServers(raw);
        AgentRuntimeProperties.Server ok = mcp.getServers().get("ok");
        ok.setTransport("stdio");
        ok.setCommand("echo");

        assertThat(McpToolsConfigFactory.toServers(mcp, key -> null)).containsOnlyKeys("ok");
    }

    /** stdio 且 command 空白（本机用空环境变量盖现网路径）不进入清单。 */
    @Test
    void skipsStdioWithoutCommand() {
        AgentRuntimeProperties.Server blank = new AgentRuntimeProperties.Server();
        blank.setTransport("stdio");
        blank.setCommand("  ");
        AgentRuntimeProperties.Server ok = new AgentRuntimeProperties.Server();
        ok.setTransport("stdio");
        ok.setCommand("echo");
        AgentRuntimeProperties.Mcp mcp = new AgentRuntimeProperties.Mcp();
        mcp.setServers(Map.of("blank", blank, "ok", ok));

        assertThat(McpToolsConfigFactory.toServers(mcp, key -> null)).containsOnlyKeys("ok");
    }
}
