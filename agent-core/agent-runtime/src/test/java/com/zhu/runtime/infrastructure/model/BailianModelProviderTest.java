package com.zhu.runtime.infrastructure.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.spi.ModelProvider;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/** 百炼 OpenAI 兼容模式 provider：bailian:glm-5.4 等第三方模型坐标。 */
class BailianModelProviderTest {

    private final BailianModelProvider provider = new BailianModelProvider();

    @Test
    void providerIdAndSupportsBailianCoordinates() {
        assertThat(provider.providerId()).isEqualTo("bailian");
        assertThat(provider.supports("bailian:glm-5.4")).isTrue();
        assertThat(provider.supports("bailian:ZHIPU/GLM-5.4")).isTrue();
        assertThat(provider.supports("bailian:kimi-k3.1-pro")).isTrue();
        assertThat(provider.supports("bailian:")).isFalse();
        assertThat(provider.supports("dashscope:qwen-plus")).isFalse();
        assertThat(provider.supports(null)).isFalse();
    }

    @Test
    void createsModelUsingDashScopeKeyByDefault() {
        Map<String, String> env = Map.of("DASHSCOPE_API_KEY", "test-key");
        Model model = BailianModelProvider.create(
                "bailian:glm-5.4", ModelCreationContext.empty(), env::get);
        assertThat(model).isNotNull();
        assertThat(model.getModelName()).isEqualTo("glm-5.4");
    }

    @Test
    void dedicatedBailianKeyAndBaseUrlOverrideAreAccepted() {
        Map<String, String> env = Map.of(
                "BAILIAN_API_KEY", "bailian-key",
                "BAILIAN_BASE_URL", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/");
        Model model = BailianModelProvider.create(
                "bailian:kimi-k3.1-pro", ModelCreationContext.empty(), env::get);
        assertThat(model.getModelName()).isEqualTo("kimi-k3.1-pro");
    }

    @Test
    void missingKeyOrBlankModelNameIsRejected() {
        assertThatThrownBy(() -> BailianModelProvider.create(
                "bailian:glm-5.4", ModelCreationContext.empty(), key -> null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DASHSCOPE_API_KEY");
        assertThatThrownBy(() -> BailianModelProvider.create(
                "bailian:   ", ModelCreationContext.empty(), key -> "test-key"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> BailianModelProvider.create(
                "dashscope:glm-5.4", ModelCreationContext.empty(), key -> "test-key"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void serviceLoaderRegistersBailianProvider() {
        boolean found = false;
        for (ModelProvider candidate : ServiceLoader.load(ModelProvider.class)) {
            if ("bailian".equals(candidate.providerId())) {
                found = true;
                assertThat(candidate.supports("bailian:glm-5.4")).isTrue();
            }
        }
        assertThat(found).as("ServiceLoader 应能发现 bailian ModelProvider").isTrue();
    }
}
