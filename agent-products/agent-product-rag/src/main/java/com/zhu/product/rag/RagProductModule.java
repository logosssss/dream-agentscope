package com.zhu.product.rag;

import com.zhu.product.api.ProductModule;
import com.zhu.runtime.application.turn.ResolvedChatModel;
import com.zhu.runtime.infrastructure.agent.CatalogToolRegistrar;
import com.zhu.runtime.infrastructure.agent.CatalogToolRegistrationReport;
import com.zhu.runtime.infrastructure.agent.NacosSkillRepositoryProvider;
import com.zhu.runtime.infrastructure.tool.KnowledgeSearchTool;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.api.prompt.PromptService;
import com.zhu.semantic.api.tool.ToolCatalogService;
import com.zhu.semantic.contract.product.CompletionCriteria;
import com.zhu.semantic.contract.tool.ProductTool;
import com.zhu.semantic.contract.tool.ToolDescriptor;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 知识库问答产品（agentId=rag-v1，非 main Agent）。
 *
 * <p>只挂 {@code knowledge_search} 一个目录工具；多轮会话持久化保持开启，承接追问；
 * 不带长期记忆（记忆工具与钩子都关）；推理上限固定 4 轮。
 * 提示词走平台键 {@link PlatformPrompt#RAG_SYSTEM_KEY}，外部取不到用 {@link RagPrompt#SYSTEM}。
 * 公共项已由 {@code HarnessAgentFactory.configureCommon} 关掉 shell、动态技能、压缩与工具结果淘汰。
 */
@Component
public class RagProductModule implements ProductModule {

    private static final Logger LOG = Logger.getLogger(RagProductModule.class.getName());

    /** 固定标识。与 docs-v1 区分：文档站单篇问答走专有入口。 */
    public static final String AGENT_ID = "rag-v1";

    /** 推理上限：给 1~2 次检索 + 最终回答留余量。 */
    public static final int MAX_ITERATIONS = 4;

    private final ResolvedChatModel chatModel;

    private final PromptService prompts;

    private final ToolCatalogService catalog;

    private final List<ProductTool> productTools;

    private final CatalogToolRegistrar toolRegistrar = new CatalogToolRegistrar();

    private NacosSkillRepositoryProvider nacosSkills;

    /**
     * @param chatModel    已解析的模型名（与搭子共用同一份运行配置）
     * @param prompts      平台提示词读取口（Nacos → 兜底）
     * @param catalog      全局工具目录，可为空（MySQL 关闭时为空目录）
     * @param productTools 容器里全部业务工具实现，按目录过滤后再注册
     */
    public RagProductModule(
            ResolvedChatModel chatModel,
            PromptService prompts,
            ToolCatalogService catalog,
            List<ProductTool> productTools) {
        this.chatModel = chatModel;
        this.prompts = prompts;
        this.catalog = catalog;
        this.productTools = productTools == null ? List.of() : List.copyOf(productTools);
    }

    /** Nacos 只读 Skill 仓库可选注入；手工单测不设时跳过。 */
    @Autowired(required = false)
    public void setNacosSkills(NacosSkillRepositoryProvider nacosSkills) {
        this.nacosSkills = nacosSkills;
    }

    @Override
    public String agentId() {
        return AGENT_ID;
    }

    /** 不是 main：默认对话入口仍归搭子。 */
    @Override
    public boolean mainAgent() {
        return false;
    }

    /** 只留知识检索一个工具；目录为空时返回空列表。 */
    @Override
    public List<ToolDescriptor> tools() {
        List<ToolDescriptor> enabled = catalog == null ? null : catalog.listEnabled();
        if (enabled == null || enabled.isEmpty()) {
            return List.of();
        }
        return enabled.stream()
                .filter(descriptor -> descriptor != null && KnowledgeSearchTool.TOOL_ID.equals(descriptor.toolId()))
                .toList();
    }

    /** 固定 4 轮。 */
    @Override
    public CompletionCriteria completion() {
        return new CompletionCriteria(MAX_ITERATIONS);
    }

    /** 任何键都返回本地兜底。 */
    @Override
    public String promptFallback(String key) {
        return RagPrompt.SYSTEM;
    }

    /**
     * 装配时读一次：平台键优先，Nacos 缺失或读取失败时由 {@link PromptService} 退回兜底。
     * 改了模板要重启或重建 Agent 才生效，不做按请求切换。
     */
    public String systemPrompt() {
        if (prompts == null) {
            return promptFallback(PlatformPrompt.RAG_SYSTEM_KEY);
        }
        return prompts.get(PlatformPrompt.RAG_SYSTEM_KEY, Map.of(), promptFallback(PlatformPrompt.RAG_SYSTEM_KEY));
    }

    /**
     * 在公共项之后定制本 Agent：
     * 关网页 / 文件 / 记忆工具 / 记忆钩子 / 子代理；会话持久化保持默认开启。
     * 不挂任何自写中间件，不调用 disableSessionPersistence。
     */
    @Override
    public void customize(HarnessAgent.Builder builder) {
        String prompt = systemPrompt();
        if (nacosSkills != null && nacosSkills.active()) {
            prompt = prompt + "\n\n" + NacosSkillRepositoryProvider.SKILL_USAGE_HINT;
        }
        builder.disableWebTools();
        builder.disableFilesystemTools();
        builder.disableMemoryTools();
        builder.disableMemoryHooks();
        builder.disableSubagents();
        builder.name("rag")
                .agentId(AGENT_ID)
                .model(chatModel.resolve(null))
                .sysPrompt(prompt)
                .maxIters(completion().maxIterations());
        if (nacosSkills != null) {
            nacosSkills.attach(builder);
        }
    }

    /** 目录工具挂到本 Agent 的 Toolkit；经过滤后只会注册 knowledge_search。 */
    @Override
    public void attachTools(HarnessAgent agent) {
        if (agent == null) {
            return;
        }
        CatalogToolRegistrationReport report = toolRegistrar.register(agent.getToolkit(), tools(), productTools);
        if (!report.failed().isEmpty()) {
            LOG.warning("rag catalog tools partial failure failed=" + report.failed()
                    + " registered=" + report.registered());
        }
    }
}
