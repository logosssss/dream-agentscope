package com.zhu.runtime.infrastructure.model;

import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelContextWindows;
import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.spi.ModelProvider;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.extensions.model.openai.OpenAIModelProviderSupport;
import io.agentscope.extensions.model.openai.formatter.OpenAIChatFormatter;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 百炼 OpenAI 兼容模式 provider：{@code bailian:模型名}，用于 glm-5.4 / kimi-k3.1-pro /
 * deepseek-v4.1-flash-* / qwen4-35b-a3b 等百炼平台上非 DashScope 原生协议的模型。
 *
 * <p>百炼的 OpenAI 兼容接口为 {@code https://dashscope.aliyuncs.com/compatible-mode/v1}；
 * 与自带 {@code dashscope:} provider（走百炼原生 text-generation 接口、只支持 Qwen 原生模型）
 * 分开，避免把第三方模型发到不支持的接口。API Key 复用 {@code DASHSCOPE_API_KEY}（也可用
 * {@code BAILIAN_API_KEY} 单独指定）；base URL 可用 {@code BAILIAN_BASE_URL} 覆盖。</p>
 */
public final class BailianModelProvider implements ModelProvider {

    /** provider 坐标前缀，例如 bailian:glm-5.4。 */
    public static final String PROVIDER_ID = "bailian";

    /** 百炼 OpenAI 兼容模式默认 base URL。 */
    public static final String DEFAULT_BASE_URL =
            "https://dashscope.aliyuncs.com/compatible-mode/v1";

    private static final String PREFIX = PROVIDER_ID + ":";

    private static final Pattern MODEL_ID = Pattern.compile(Pattern.quote(PREFIX) + ".+");

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public boolean supports(String modelId) {
        return modelId != null && MODEL_ID.matcher(modelId).matches();
    }

    @Override
    public Model create(String modelId) {
        return create(modelId, ModelCreationContext.empty());
    }

    @Override
    public Model create(String modelId, ModelCreationContext context) {
        return create(modelId, context, System::getenv);
    }

    /** 环境变量可注入，便于单测不依赖进程环境。 */
    static Model create(String modelId, ModelCreationContext context, Function<String, String> env) {
        if (modelId == null || !modelId.startsWith(PREFIX)) {
            throw new IllegalArgumentException("Unsupported bailian model id: " + modelId);
        }
        String modelName = trimToNull(modelId.substring(PREFIX.length()));
        if (modelName == null) {
            throw new IllegalArgumentException("bailian model name must not be blank");
        }
        ModelCreationContext creationContext = context == null ? ModelCreationContext.empty() : context;
        Function<String, String> lookup = env == null ? System::getenv : env;
        String apiKey = firstNonBlank(
                creationContext.getApiKey(),
                lookup.apply("BAILIAN_API_KEY"),
                lookup.apply("DASHSCOPE_API_KEY"));
        if (apiKey == null) {
            throw new IllegalStateException(
                    "Environment variable DASHSCOPE_API_KEY/BAILIAN_API_KEY is required to auto-create model: "
                            + modelId);
        }
        String baseUrl = firstNonBlank(
                creationContext.getBaseUrl(),
                lookup.apply("BAILIAN_BASE_URL"),
                lookup.apply("DASHSCOPE_COMPATIBLE_BASE_URL"),
                DEFAULT_BASE_URL);
        baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;

        int contextWindow = ModelContextWindows.lookup(modelName, ModelContextWindows.DASHSCOPE);
        if (contextWindow <= 0) {
            contextWindow = ModelContextWindows.lookup(modelName, ModelContextWindows.GLM);
        }
        if (contextWindow <= 0) {
            contextWindow = ModelContextWindows.lookup(modelName, ModelContextWindows.DEEPSEEK);
        }
        if (contextWindow <= 0) {
            contextWindow = ModelContextWindows.lookup(modelName, ModelContextWindows.KIMI);
        }
        if (contextWindow <= 0) {
            contextWindow = 128_000;
        }

        OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .stream(creationContext.getStream() != null ? creationContext.getStream() : true)
                .baseUrl(baseUrl)
                .formatter(new OpenAIChatFormatter())
                // 兼容模式模型结构输出/指定 tool_choice 支持不一，统一走更稳的通用路径。
                .nativeStructuredOutput(false)
                .supportsToolChoiceSpecific(false)
                .contextWindowSize(contextWindow);
        OpenAIModelProviderSupport.applyAdvancedOptions(builder, creationContext);
        return builder.build();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }
}
