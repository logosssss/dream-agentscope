package com.zhu.runtime.infrastructure.agent;

import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.Optional;

/**
 * 从 Nacos MCP 管理读取一个 MCP Server 的最小缝。
 * 明确不存在/已下线/无可用远程端点时返回 empty；暂时失败（网络、超时、解析异常等）抛异常。
 */
@FunctionalInterface
public interface NacosMcpLoader {

    /**
     * @param serverName Nacos MCP Server 名称（如 ai.sidetrip.connect/weather）
     * @return 可直接挂到 Harness 的 MCP 配置；明确不可用时返回 empty
     */
    Optional<McpServerConfig> load(String serverName) throws Exception;
}
