package com.zhu.runtime.infrastructure.agent;

import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.harness.agent.tools.McpServerConfig;
import io.agentscope.harness.agent.tools.ToolsConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.logging.Logger;

/**
 * 运行层：把 {@link AgentRuntimeProperties.Mcp} 转成 Harness {@link ToolsConfig}。
 * 空清单返回 null，调用方不得设 {@code toolsConfig}，避免覆盖工作区默认工具过滤。
 * 字符串里的 {@code ${ENV}} 在此展开；缺省环境变量按空串，密钥不进 Nacos 明文。
 */
public final class McpToolsConfigFactory {

    private static final Logger LOG = Logger.getLogger(McpToolsConfigFactory.class.getName());

    /** 同一环境里每个缺失命令只提示一次，避免每轮重建 Agent 都刷一条警告。 */
    private static final Set<String> MISSING_COMMAND_LOGGED = ConcurrentHashMap.newKeySet();

    /** 仅匹配 {@code ${NAME}}；NAME 为字母/数字/下划线。 */
    private static final Pattern ENV_PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");

    private McpToolsConfigFactory() {
    }

    /**
     * 有有效 server 时构造 ToolsConfig；否则 null。
     * 默认工具过滤保持框架默认（defaultToolsEnabled=true），只挂 mcpServers。
     */
    public static ToolsConfig createOrNull(AgentRuntimeProperties.Mcp mcp) {
        return createOrNull(mcp, McpToolsConfigFactory::lookupEnv);
    }

    /**
     * 同上，但环境变量解析可注入：占位符解析不到时 server 会被跳过，
     * 参数列表只出现在环境里的用例就没法断言结果。生产走真实环境，单测传假表。
     */
    public static ToolsConfig createOrNull(AgentRuntimeProperties.Mcp mcp, UnaryOperator<String> envLookup) {
        Map<String, McpServerConfig> servers = toServers(mcp, envLookup);
        if (servers.isEmpty()) {
            return null;
        }
        ToolsConfig tools = new ToolsConfig();
        tools.setMcpServers(servers);
        return tools;
    }

    /**
     * 属性 → 框架 McpServerConfig；跳过空名与 null 项。
     * {@code envLookup} 可注入，便于单测不碰真实进程环境。
     */
    public static Map<String, McpServerConfig> toServers(
            AgentRuntimeProperties.Mcp mcp,
            UnaryOperator<String> envLookup) {
        Map<String, McpServerConfig> out = new LinkedHashMap<>();
        if (mcp == null || mcp.getServers() == null || mcp.getServers().isEmpty()) {
            return out;
        }
        UnaryOperator<String> lookup = envLookup == null ? McpToolsConfigFactory::lookupEnv : envLookup;
        for (Map.Entry<String, AgentRuntimeProperties.Server> entry : mcp.getServers().entrySet()) {
            String name = entry.getKey();
            AgentRuntimeProperties.Server src = entry.getValue();
            if (name == null || name.isBlank() || src == null) {
                continue;
            }
            McpServerConfig cfg = toServerConfig(src, lookup);
            // stdio 无 command 时不装配：本机可用空环境变量盖掉现网 Linux 路径，避免 CreateProcess 刷错。
            if (isStdioWithoutCommand(cfg)) {
                continue;
            }
            // 可选（非 required）的 stdio server：本机没有该可执行文件时直接跳过，
            // 不在每轮创建 Agent 时都让框架启动子进程并抛 CreateProcess 错误。
            // 现网 Linux 路径存在且可执行则照常注册；required=true 保持框架的硬失败语义。
            if (!cfg.isRequired() && !stdioCommandAvailable(cfg)) {
                if (MISSING_COMMAND_LOGGED.add(name + "|" + cfg.getCommand())) {
                    LOG.warning("MCP server skipped, stdio command not executable on this host: name=" + name);
                }
                continue;
            }
            out.put(name.trim(), cfg);
        }
        return out;
    }

    /** stdio（含默认空传输）且 command 空白 → 视为未配置。 */
    private static boolean isStdioWithoutCommand(McpServerConfig cfg) {
        if (cfg == null) {
            return true;
        }
        String transport = cfg.getTransport();
        boolean stdio = transport == null || transport.isBlank()
                || "stdio".equalsIgnoreCase(transport.trim());
        if (!stdio) {
            return false;
        }
        String command = cfg.getCommand();
        return command == null || command.isBlank();
    }

    /**
     * stdio server 的 command 在当前主机是否可执行。
     * 只检查带路径分隔符的 command（如 /opt/... 或 C:\...\x.exe）；裸命令（npx、uvx、docker 等）
     * 交给框架按 PATH 解析，这里不预判。命令不存在/不可执行返回 false。
     */
    private static boolean stdioCommandAvailable(McpServerConfig cfg) {
        if (cfg == null) {
            return false;
        }
        String transport = cfg.getTransport();
        boolean stdio = transport == null || transport.isBlank()
                || "stdio".equalsIgnoreCase(transport.trim());
        if (!stdio) {
            return true;
        }
        String command = cfg.getCommand();
        if (command == null || command.isBlank()) {
            return false;
        }
        if (!command.contains("/") && !command.contains("\\")) {
            return true;
        }
        try {
            Path path = Paths.get(command);
            return Files.isRegularFile(path) && Files.isExecutable(path);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** 单项映射；required 默认 false，交给框架做硬/软失败。 */
    private static McpServerConfig toServerConfig(
            AgentRuntimeProperties.Server src,
            UnaryOperator<String> envLookup) {
        McpServerConfig cfg = new McpServerConfig();
        cfg.setTransport(resolve(src.getTransport(), envLookup));
        cfg.setCommand(resolve(src.getCommand(), envLookup));
        cfg.setArgs(resolveList(src.getArgs(), envLookup));
        cfg.setEnv(resolveMap(src.getEnv(), envLookup));
        cfg.setUrl(resolve(src.getUrl(), envLookup));
        cfg.setHeaders(resolveMap(src.getHeaders(), envLookup));
        cfg.setQueryParams(resolveMap(src.getQueryParams(), envLookup));
        cfg.setRequired(src.isRequired());
        cfg.setPrefixToolNames(src.isPrefixToolNames());
        cfg.setDefaultToolsEnabled(src.isDefaultToolsEnabled());
        cfg.setEnableTools(copyList(src.getEnableTools()));
        cfg.setDisableTools(copyList(src.getDisableTools()));
        if (src.getTimeout() != null) {
            cfg.setTimeout(src.getTimeout());
        }
        if (src.getInitializationTimeout() != null) {
            cfg.setInitializationTimeout(src.getInitializationTimeout());
        }
        return cfg;
    }

    /** 展开字符串中全部 {@code ${ENV}}；lookup 返回 null 时按空串。 */
    static String resolve(String raw, UnaryOperator<String> envLookup) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        Matcher matcher = ENV_PLACEHOLDER.matcher(raw);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = envLookup.apply(key);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : value));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static List<String> resolveList(List<String> raw, UnaryOperator<String> envLookup) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(raw.size());
        for (String item : raw) {
            out.add(resolve(item, envLookup));
        }
        return List.copyOf(out);
    }

    private static Map<String, String> resolveMap(Map<String, String> raw, UnaryOperator<String> envLookup) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            out.put(e.getKey(), resolve(e.getValue(), envLookup));
        }
        return Map.copyOf(out);
    }

    private static List<String> copyList(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.copyOf(raw.stream().filter(Objects::nonNull).toList());
    }

    /** 先 getenv，再 system property；都没有返回 null。 */
    static String lookupEnv(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String fromEnv = System.getenv(key);
        if (fromEnv != null) {
            return fromEnv;
        }
        return System.getProperty(key);
    }
}
