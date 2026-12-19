package com.zhu.bootstrap;

import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.ai.model.prompt.PromptVariable;
import com.alibaba.nacos.api.exception.NacosException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.application.prompt.PromptStatusInspector;
import com.zhu.semantic.application.prompt.PromptStatusView;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccess;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 管理端 Prompt 状态探测：直接读 Nacos 最新版并校验静态模板；不返回模板正文。
 */
class PromptStatusInspectorTest {

    @Test
    void notConfiguredShowsCodeFallbackForAllManagedKeys() {
        PromptStatusView view = PromptStatusInspector.inspect(false, null);

        assertThat(view.nacosConfigured()).isFalse();
        assertThat(view.checkedAt()).isNotBlank();
        assertThat(view.items()).hasSize(4);
        assertThat(view.items()).extracting(PromptStatusView.Item::key)
                .containsExactlyElementsOf(PlatformPrompt.managedKeys());
        assertThat(view.items()).allSatisfy(item -> {
            assertThat(item.source()).isEqualTo("CODE_FALLBACK");
            assertThat(item.validity()).isEqualTo("NOT_CONFIGURED");
            assertThat(item.nacosVersion()).isNull();
            assertThat(item.fallbackAvailable()).isTrue();
            assertThat(item.error()).isEqualTo("Nacos 未配置");
        });
    }

    @Test
    void validPromptsShowNacosSourceAndVersion() {
        FakeAccess access = new FakeAccess();
        for (PlatformPrompt.ManagedPrompt managed : PlatformPrompt.MANAGED) {
            access.results.put(managed.key(), prompt(managed.key(), "1.0.7", "模型正文秘密内容"));
        }

        PromptStatusView view = PromptStatusInspector.inspect(true, access);

        assertThat(view.nacosConfigured()).isTrue();
        assertThat(view.items()).hasSize(4);
        assertThat(view.items()).allSatisfy(item -> {
            assertThat(item.source()).isEqualTo("NACOS");
            assertThat(item.validity()).isEqualTo("OK");
            assertThat(item.nacosVersion()).isEqualTo("1.0.7");
            assertThat(item.error()).isNull();
            assertThat(item.fallbackAvailable()).isTrue();
        });
    }

    /** 模板里的变量在 Nacos 变量列表里有默认值时视为合法；缺默认值仍判不合法。 */
    @Test
    void variablesWithDefaultsAreValid() throws Exception {
        FakeAccess access = new FakeAccess();
        Prompt valid = prompt("prompt.companion.system", "1.0.2", "示例：{{query}} / {{doc_id}} / {{user_input}} / {{summary}}");
        valid.setVariables(List.of(
                new PromptVariable("query", "平台设计文档", ""),
                new PromptVariable("doc_id", "DOC-001", ""),
                new PromptVariable("user_input", "平台怎么设计", ""),
                new PromptVariable("summary", "文档摘要", "")));
        access.results.put("prompt.companion.system", valid);
        Prompt missing = prompt("prompt.rag.system", "1.0.3", "问题：{{query}}");
        missing.setVariables(List.of(new PromptVariable("query", null, "没有默认值")));
        access.results.put("prompt.rag.system", missing);

        PromptStatusView view = PromptStatusInspector.inspect(true, access);

        assertThat(view.items().get(0).source()).isEqualTo("NACOS");
        assertThat(view.items().get(0).validity()).isEqualTo("OK");
        assertThat(view.items().get(0).nacosVersion()).isEqualTo("1.0.2");

        assertThat(view.items().get(1).source()).isEqualTo("CODE_FALLBACK");
        assertThat(view.items().get(1).validity()).isEqualTo("PLACEHOLDER");
        assertThat(view.items().get(1).nacosVersion()).isEqualTo("1.0.3");
        assertThat(view.items().get(1).error()).contains("未提供默认值");
        // 状态响应仍不能带出模板正文或变量默认值。
        String json = new ObjectMapper().writeValueAsString(view);
        assertThat(json).doesNotContain("平台设计文档").doesNotContain("DOC-001").doesNotContain("平台怎么设计");
    }

    @Test
    void blankPlaceholderMissingAndFailedFetchAreDistinguishedWithoutLeakingBody() throws Exception {
        FakeAccess access = new FakeAccess();
        access.results.put("prompt.companion.system", prompt("prompt.companion.system", "1.0.1", "   "));
        access.results.put("prompt.rag.system", prompt("prompt.rag.system", "1.0.2", "RAG 正文 {{userName}} 秘密"));
        access.results.put("prompt.docs.system", null);
        access.results.put("prompt.eval.judge.system",
                new NacosException(NacosException.SERVER_ERROR, "server secret detail"));

        PromptStatusView view = PromptStatusInspector.inspect(true, access);

        PromptStatusView.Item companion = view.items().get(0);
        assertThat(companion.source()).isEqualTo("CODE_FALLBACK");
        assertThat(companion.validity()).isEqualTo("BLANK");
        assertThat(companion.nacosVersion()).isEqualTo("1.0.1");
        assertThat(companion.error()).isEqualTo("模板为空");

        PromptStatusView.Item rag = view.items().get(1);
        assertThat(rag.source()).isEqualTo("CODE_FALLBACK");
        assertThat(rag.validity()).isEqualTo("PLACEHOLDER");
        assertThat(rag.nacosVersion()).isEqualTo("1.0.2");
        assertThat(rag.error()).contains("未提供默认值的变量");

        PromptStatusView.Item docs = view.items().get(2);
        assertThat(docs.source()).isEqualTo("CODE_FALLBACK");
        assertThat(docs.validity()).isEqualTo("NOT_FOUND");
        assertThat(docs.nacosVersion()).isNull();

        PromptStatusView.Item judge = view.items().get(3);
        assertThat(judge.source()).isEqualTo("NACOS_ERROR");
        assertThat(judge.validity()).isEqualTo("FETCH_FAILED");
        assertThat(judge.error()).startsWith("拉取失败：");
        assertThat(view.items()).allSatisfy(item -> assertThat(item.fallbackAvailable()).isTrue());

        // 响应里绝不能出现模板正文或服务端错误详情。
        String json = new ObjectMapper().writeValueAsString(view);
        assertThat(json).doesNotContain("模型正文秘密内容").doesNotContain("userName")
                .doesNotContain("server secret detail");
        // 占位符错误类别保留说明（上面的断言检查的是具体正文未被带出）。
        assertThat(json).contains("\"validity\":\"PLACEHOLDER\"");
    }

    @Test
    void notFoundExceptionAndUnavailableClientAreClassified() throws Exception {
        FakeAccess access = new FakeAccess();
        access.results.put("prompt.companion.system", new NacosException(NacosException.NOT_FOUND, "no prompt"));
        PromptStatusView view = PromptStatusInspector.inspect(true, access);
        assertThat(view.items().get(0).validity()).isEqualTo("NOT_FOUND");
        assertThat(view.items().get(0).source()).isEqualTo("CODE_FALLBACK");

        FakeAccess down = new FakeAccess();
        down.available = false;
        PromptStatusView unavailable = PromptStatusInspector.inspect(true, down);
        assertThat(unavailable.items()).allSatisfy(item -> {
            assertThat(item.source()).isEqualTo("NACOS_ERROR");
            assertThat(item.validity()).isEqualTo("FETCH_FAILED");
            assertThat(item.error()).isEqualTo("Nacos 客户端不可用");
        });
        assertThat(down.fetches).isEmpty();
    }

    private static Prompt prompt(String key, String version, String template) {
        Prompt prompt = new Prompt();
        prompt.setPromptKey(key);
        prompt.setVersion(version);
        prompt.setTemplate(template);
        return prompt;
    }

    /** 内存替身：fetch 按 key 返回 Prompt、null 或抛异常。 */
    static final class FakeAccess implements NacosPromptAccess {
        boolean available = true;
        final Map<String, Object> results = new HashMap<>();
        final List<String> fetches = new java.util.ArrayList<>();

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public Prompt subscribe(String key, Consumer<Prompt> onChange) {
            throw new UnsupportedOperationException("status probe only fetches");
        }

        @Override
        public Prompt fetch(String key) throws Exception {
            fetches.add(key);
            Object value = results.get(key);
            if (value instanceof Exception error) {
                throw error;
            }
            return (Prompt) value;
        }

        @Override
        public void close() {
        }
    }
}
