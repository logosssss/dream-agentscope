package com.zhu.bootstrap;

import com.zhu.common.exception.BusinessException;
import com.zhu.semantic.application.prompt.PromptAppService;
import com.zhu.semantic.infrastructure.nacos.PromptSource;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 外部提示词缺失或失败时必须退回调用方的兜底，不能变成空串。
 */
class PromptServiceTest {

    /** 给齐的变量会替换。还留着占位符时退回兜底，不把原文交给模型。 */
    @Test
    void incompletePlaceholderUsesFallback() {
        PromptAppService prompts = new PromptAppService(key -> "你好 {{name}}，{{unknown}}");

        String text = prompts.get("prompt.platform.system", Map.of("name", "张三"), "fallback");

        assertThat(text).isEqualTo("fallback");
    }

    /** 占位符都有值时用渲染结果。 */
    @Test
    void rendersKnownVariables() {
        PromptAppService prompts = new PromptAppService(key -> "你好 {{name}}");

        String text = prompts.get("prompt.platform.system", Map.of("name", "张三"), "fallback");

        assertThat(text).isEqualTo("你好 张三");
    }

    /** 来源返回空白，或直接抛错，都用 fallback，不把异常抛给对话。 */
    @Test
    void blankOrFailureUsesFallback() {
        PromptAppService blank = new PromptAppService(key -> "  ");
        PromptAppService failed = new PromptAppService(key -> {
            throw new IllegalStateException("nacos down");
        });

        assertThat(blank.get("prompt.platform.system", Map.of(), "keep")).isEqualTo("keep");
        assertThat(failed.get("prompt.platform.system", Map.of(), "keep")).isEqualTo("keep");
    }

    /** 兜底本身为空时拒绝，避免空提示词进入模型。 */
    @Test
    void blankFallbackIsRejected() {
        PromptSource source = key -> "from-source";
        PromptAppService prompts = new PromptAppService(source);

        assertThatThrownBy(() -> prompts.get("prompt.platform.system", Map.of(), " "))
                .isInstanceOf(BusinessException.class);
    }

    /** 静态提示词下，任何占位符痕迹（含未闭合）都回退兜底，不把原文交给模型。 */
    @Test
    void malformedPlaceholderUsesFallback() {
        PromptAppService prompts = new PromptAppService(key -> "你好 {{name");

        assertThat(prompts.get("prompt.companion.system", Map.of(), "fallback")).isEqualTo("fallback");
    }

    /** 来源默认值（如 Nacos 变量列表默认值）参与渲染；调用方传入的变量优先覆盖默认值。 */
    @Test
    void usesSourceDefaultsAndCallerVariablesOverrideThem() {
        PromptSource source = new PromptSource() {
            @Override
            public String load(String key) {
                return "示例：{{query}} / {{doc_id}}，真正的 {{name}}";
            }

            @Override
            public Map<String, String> defaultVariables(String key) {
                return Map.of("query", "默认查询", "doc_id", "DOC-001", "name", "默认名");
            }
        };
        PromptAppService prompts = new PromptAppService(source);

        assertThat(prompts.get("prompt.companion.system", Map.of(), "fallback"))
                .isEqualTo("示例：默认查询 / DOC-001，真正的 默认名");
        assertThat(prompts.get("prompt.companion.system", Map.of("name", "张三"), "fallback"))
                .isEqualTo("示例：默认查询 / DOC-001，真正的 张三");
    }

    /** 模板里的变量没有来源默认值、调用方也没传时，回退兜底。 */
    @Test
    void missingVariableValueUsesFallback() {
        PromptSource source = new PromptSource() {
            @Override
            public String load(String key) {
                return "示例：{{query}}";
            }
        };
        PromptAppService prompts = new PromptAppService(source);

        assertThat(prompts.get("prompt.companion.system", Map.of(), "fallback")).isEqualTo("fallback");
        assertThat(prompts.get("prompt.companion.system", Map.of("query", "问题"), "fallback"))
                .isEqualTo("示例：问题");
    }
}
