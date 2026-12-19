package com.zhu.product.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhu.runtime.application.turn.ResolvedChatModel;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.api.prompt.PromptService;
import com.zhu.semantic.api.tool.ToolCatalogService;
import com.zhu.semantic.contract.tool.ProductTool;
import com.zhu.semantic.contract.tool.ToolDescriptor;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

/**
 * 知识库问答产品的纯单测：不启动 Spring、不调模型、不连数据库。
 */
class RagProductModuleTest {

    private static final String MODEL = "dashscope:qwen-plus";

    /** 标识、主从位置与固定轮数。 */
    @Test
    void identityAndBudgetAreFixed() {
        RagProductModule module = module(() -> List.of());

        assertThat(module.agentId()).isEqualTo("rag-v1");
        assertThat(module.mainAgent()).isFalse();
        assertThat(module.completion().maxIterations()).isEqualTo(4);
    }

    /** 目录里的其余工具全滤掉，只留 knowledge_search。 */
    @Test
    void toolsOnlyKeepKnowledgeSearch() {
        ToolCatalogService catalog = () -> List.of(
                descriptor("knowledge_search"),
                descriptor("echo_text"),
                descriptor("attachment_read"),
                descriptor("docs_search"));
        RagProductModule module = new RagProductModule(model(), fallbackPrompts(), catalog, List.of());

        assertThat(module.tools()).extracting(ToolDescriptor::toolId).containsExactly("knowledge_search");
    }

    /** 目录为空时没有工具。 */
    @Test
    void emptyCatalogMeansNoTools() {
        RagProductModule module = new RagProductModule(model(), fallbackPrompts(), () -> List.of(), List.of());

        assertThat(module.tools()).isEmpty();
    }

    /** 提示词先问平台键 prompt.rag.system，不传变量。 */
    @Test
    void systemPromptPrefersExternalTemplateAndAsksForTheRagKey() {
        AtomicReference<String> key = new AtomicReference<>();
        AtomicReference<Map<String, String>> vars = new AtomicReference<>();
        PromptService prompts = (k, v, fallback) -> {
            key.set(k);
            vars.set(v);
            return "Nacos RAG 模板";
        };
        RagProductModule module = new RagProductModule(model(), prompts, () -> List.of(), List.of());

        assertThat(module.systemPrompt()).isEqualTo("Nacos RAG 模板");
        assertThat(key.get()).isEqualTo(PlatformPrompt.RAG_SYSTEM_KEY);
        assertThat(vars.get()).isEmpty();
    }

    /** 外部模板缺失时用本地兜底；读取口缺席也一样。 */
    @Test
    void systemPromptFallsBackWhenExternalIsMissing() {
        RagProductModule module = new RagProductModule(model(), fallbackPrompts(), () -> List.of(), List.of());
        assertThat(module.systemPrompt()).isEqualTo(RagPrompt.SYSTEM);

        RagProductModule noPromptService = new RagProductModule(model(), null, () -> List.of(), List.of());
        assertThat(noPromptService.systemPrompt()).isEqualTo(RagPrompt.SYSTEM);
    }

    /** 关掉网页/文件/记忆工具/记忆钩子/子代理，但不关会话持久化、不挂中间件。 */
    @Test
    void customizeTurnsOffUnneededToolsButKeepsSessionPersistence() {
        HarnessAgent.Builder builder = mock(HarnessAgent.Builder.class, Answers.RETURNS_SELF);
        RagProductModule module = module(() -> List.of());

        module.customize(builder);

        verify(builder).name("rag");
        verify(builder).agentId("rag-v1");
        verify(builder).model(MODEL);
        verify(builder).sysPrompt(RagPrompt.SYSTEM);
        verify(builder).maxIters(4);
        verify(builder).disableWebTools();
        verify(builder).disableFilesystemTools();
        verify(builder).disableMemoryTools();
        verify(builder).disableMemoryHooks();
        verify(builder).disableSubagents();
        verify(builder, never()).disableSessionPersistence();
        verify(builder, never()).middleware(any());
    }

    /** 挂工具时只有 knowledge_search 进 Toolkit，echo_text 即使有实现也不注册。 */
    @Test
    void attachToolsRegistersOnlyKnowledgeSearch() {
        ProductTool knowledge = new ToolStub("knowledge_search", new KnowledgeStub());
        ProductTool echo = new ToolStub("echo_text", new EchoStub());
        ToolCatalogService catalog = () -> List.of(descriptor("knowledge_search"), descriptor("echo_text"));
        RagProductModule module =
                new RagProductModule(model(), fallbackPrompts(), catalog, List.of(knowledge, echo));
        HarnessAgent agent = mock(HarnessAgent.class);
        Toolkit toolkit = new Toolkit();
        when(agent.getToolkit()).thenReturn(toolkit);

        module.attachTools(agent);

        assertThat(toolkit.getToolNames()).containsExactly("knowledge_search");
    }

    private static RagProductModule module(ToolCatalogService catalog) {
        return new RagProductModule(model(), fallbackPrompts(), catalog, List.of());
    }

    private static ResolvedChatModel model() {
        ResolvedChatModel model = mock(ResolvedChatModel.class);
        when(model.resolve(null)).thenReturn(MODEL);
        return model;
    }

    private static PromptService fallbackPrompts() {
        return (key, variables, fallback) -> fallback;
    }

    private static ToolDescriptor descriptor(String id) {
        return new ToolDescriptor(id, id, id);
    }

    private record ToolStub(String toolId, Object target) implements ProductTool {
    }

    /** 目录视角为 knowledge_search 的实现。 */
    private static final class KnowledgeStub {
        @Tool(name = "knowledge_search", description = "检索知识库")
        public String search(@ToolParam(name = "query", description = "检索问题") String query) {
            return query;
        }
    }

    /** 目录视角为 echo_text 的干扰项。 */
    private static final class EchoStub {
        @Tool(name = "echo_text", description = "回声")
        public String echo(@ToolParam(name = "text", description = "文本") String text) {
            return text;
        }
    }
}
