package com.example.minimal;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Agent 的全部装配：一个 HarnessAgent + 一个工具。
 *
 * <p>这里只调 name / agentId / sysPrompt / model / toolkit 五个 Builder 方法，
 * 其余全部用框架默认（记忆、压缩、工具结果淘汰都在默认值里，不写任何 disable*）。
 * 与本仓库 HarnessAgentFactory 的差别就在这里：那边关掉了框架默认，再挂 8 个自写中间件。
 */
@Configuration
public class AgentConfig {

    /** 系统提示词直接内联；生产中可换成配置或外部文件。 */
    private static final String SYSTEM_PROMPT = """
            你是一个简洁的中文助手。需要用工具时再调用工具，回答尽量不超过三句话。
            """;

    /** 模型坐标：dashscope 扩展由 META-INF/services 自动注册，密钥读环境变量 DASHSCOPE_API_KEY。 */
    private static final String MODEL = "dashscope:qwen-plus";

    @Bean
    HarnessAgent minimalAgent() {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new DemoTool());
        return HarnessAgent.builder()
                .name("minimal")
                .agentId("minimal-v1")
                .sysPrompt(SYSTEM_PROMPT)
                .model(MODEL)
                .toolkit(toolkit)
                .build();
    }
}
