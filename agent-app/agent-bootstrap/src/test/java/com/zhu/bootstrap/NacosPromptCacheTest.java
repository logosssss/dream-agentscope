package com.zhu.bootstrap;

import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.ai.model.prompt.PromptVariable;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccess;
import com.zhu.semantic.infrastructure.nacos.NacosPromptCache;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Nacos Prompt 运行时缓存：预订阅、热更新、未命中后可生效、订阅失败重试、不可用兜底。
 * 用内存替身，不连接 Nacos。
 */
class NacosPromptCacheTest {

    @Test
    void preSubscribesAllFourManagedKeysAndReturnsInitialPrompt() {
        FakeAccess access = new FakeAccess();
        access.initial.put("prompt.rag.system", prompt("prompt.rag.system", "1.0.1", "RAG 提示词"));
        NacosPromptCache cache = new NacosPromptCache(access);

        assertThat(access.keys).containsExactlyElementsOf(PlatformPrompt.managedKeys());
        assertThat(cache.load("prompt.rag.system")).isEqualTo("RAG 提示词");
        // 未创建的键返回 null，交给 PromptAppService 回退兜底。
        assertThat(cache.load("prompt.companion.system")).isNull();
        assertThat(cache.load("prompt.docs.system")).isNull();
        assertThat(cache.load("prompt.eval.judge.system")).isNull();
        // 再次读取不重复订阅。
        cache.load("prompt.rag.system");
        assertThat(access.keys).hasSize(4);
    }

    @Test
    void hotUpdateReplacesAndBlankOrNullRemovesCachedPrompt() {
        FakeAccess access = new FakeAccess();
        access.initial.put("prompt.rag.system", prompt("prompt.rag.system", "1.0.1", "旧提示词"));
        NacosPromptCache cache = new NacosPromptCache(access);
        assertThat(cache.load("prompt.rag.system")).isEqualTo("旧提示词");

        access.emit("prompt.rag.system", prompt("prompt.rag.system", "1.0.2", "新提示词"));
        assertThat(cache.load("prompt.rag.system")).isEqualTo("新提示词");

        access.emit("prompt.rag.system", null);
        assertThat(cache.load("prompt.rag.system")).isNull();

        access.emit("prompt.rag.system", prompt("prompt.rag.system", "1.0.3", "再来一版"));
        assertThat(cache.load("prompt.rag.system")).isEqualTo("再来一版");

        access.emit("prompt.rag.system", prompt("prompt.rag.system", "1.0.4", "   "));
        assertThat(cache.load("prompt.rag.system")).isNull();
    }

    @Test
    void missingPromptCreatedLaterTakesEffectWithoutRestart() {
        FakeAccess access = new FakeAccess();
        NacosPromptCache cache = new NacosPromptCache(access);
        assertThat(cache.load("prompt.companion.system")).isNull();
        assertThat(access.subscribeCount("prompt.companion.system")).isEqualTo(1);

        // 运行期间在 Nacos 控制台新建并发布这条 Prompt，订阅事件到达后无需重启生效。
        access.emit("prompt.companion.system", prompt("prompt.companion.system", "1.0.0", "搭子提示词"));
        assertThat(cache.load("prompt.companion.system")).isEqualTo("搭子提示词");
        assertThat(access.subscribeCount("prompt.companion.system")).isEqualTo(1);
    }

    @Test
    void failedSubscriptionIsRetriedOnNextLoadInsteadOfCached() {
        FakeAccess access = new FakeAccess();
        access.failNextSubscribe.add("prompt.docs.system");
        access.initial.put("prompt.docs.system", prompt("prompt.docs.system", "1.0.0", "文档提示词"));
        NacosPromptCache cache = new NacosPromptCache(access);

        assertThat(cache.load("prompt.docs.system")).isEqualTo("文档提示词");
        assertThat(access.subscribeCount("prompt.docs.system")).isEqualTo(2);
        assertThat(cache.load("prompt.docs.system")).isEqualTo("文档提示词");
        assertThat(access.subscribeCount("prompt.docs.system")).isEqualTo(2);
    }

    @Test
    void unavailableAccessNeverSubscribesAndReadsFallThroughToNull() {
        FakeAccess access = new FakeAccess();
        access.available = false;
        NacosPromptCache cache = new NacosPromptCache(access);

        assertThat(cache.load("prompt.companion.system")).isNull();
        assertThat(cache.load("prompt.rag.system")).isNull();
        assertThat(access.keys).isEmpty();
    }

    @Test
    void closeDelegatesToAccessAndStopsServing() {
        FakeAccess access = new FakeAccess();
        access.initial.put("prompt.rag.system", prompt("prompt.rag.system", "1.0.1", "提示词"));
        NacosPromptCache cache = new NacosPromptCache(access);
        assertThat(cache.load("prompt.rag.system")).isEqualTo("提示词");

        cache.close();
        cache.close();
        assertThat(access.closed).isTrue();
        assertThat(access.closeCalls).isEqualTo(1);
        assertThat(cache.load("prompt.rag.system")).isNull();
    }

    /** Nacos 变量列表里的默认值随 Prompt 缓存一起更新；无默认值/无变量元数据返回空。 */
    @Test
    void exposesVariableDefaultsAndUpdatesThemWithPrompt() {
        FakeAccess access = new FakeAccess();
        Prompt initial = prompt("prompt.companion.system", "1.0.0", "查询 {{query}}，参考 {{doc_id}}，需要 {{required}}");
        initial.setVariables(List.of(
                new PromptVariable("query", "示例查询", "查询示例"),
                new PromptVariable("doc_id", "DOC-001", "文档示例"),
                new PromptVariable("required", null, "无默认值")));
        access.initial.put("prompt.companion.system", initial);
        NacosPromptCache cache = new NacosPromptCache(access);

        assertThat(cache.defaults("prompt.companion.system"))
                .containsEntry("query", "示例查询")
                .containsEntry("doc_id", "DOC-001")
                .doesNotContainKey("required");
        assertThat(cache.defaults("prompt.rag.system")).isEmpty();

        Prompt updated = prompt("prompt.companion.system", "1.0.1", "查询 {{query}}");
        updated.setVariables(List.of(new PromptVariable("query", "新默认值", "查询示例")));
        access.emit("prompt.companion.system", updated);
        assertThat(cache.defaults("prompt.companion.system")).containsExactly(Map.entry("query", "新默认值"));
    }

    private static Prompt prompt(String key, String version, String template) {
        Prompt prompt = new Prompt();
        prompt.setPromptKey(key);
        prompt.setVersion(version);
        prompt.setTemplate(template);
        return prompt;
    }

    /** 内存替身：记录订阅、初始值、事件推送与失败重试。 */
    static final class FakeAccess implements NacosPromptAccess {
        boolean available = true;
        boolean closed = false;
        int closeCalls = 0;
        final List<String> keys = new ArrayList<>();
        final Map<String, Integer> subscribes = new HashMap<>();
        final Map<String, Prompt> initial = new HashMap<>();
        final Map<String, Consumer<Prompt>> listeners = new HashMap<>();
        final Set<String> failNextSubscribe = new HashSet<>();

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public Prompt subscribe(String key, Consumer<Prompt> onChange) {
            keys.add(key);
            subscribes.merge(key, 1, Integer::sum);
            if (failNextSubscribe.remove(key)) {
                throw new IllegalStateException("nacos down");
            }
            listeners.put(key, onChange);
            return initial.get(key);
        }

        @Override
        public Prompt fetch(String key) {
            return initial.get(key);
        }

        @Override
        public void close() {
            closed = true;
            closeCalls++;
        }

        void emit(String key, Prompt prompt) {
            Consumer<Prompt> listener = listeners.get(key);
            if (listener != null) {
                listener.accept(prompt);
            }
        }

        int subscribeCount(String key) {
            return subscribes.getOrDefault(key, 0);
        }
    }
}
