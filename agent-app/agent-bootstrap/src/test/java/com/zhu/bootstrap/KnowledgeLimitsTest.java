package com.zhu.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.zhu.access.api.advice.AccessExceptionHandler;
import com.zhu.access.api.controller.knowledge.KnowledgeController;
import com.zhu.access.api.dto.knowledge.KnowledgeLimits;
import com.zhu.access.application.auth.gate.AccessAccountGate;
import com.zhu.access.application.knowledge.KnowledgeAppService;
import com.zhu.access.config.KnowledgeProperties;
import com.zhu.bootstrap.nacos.NacosStartupConfigSupport;
import com.zhu.common.dto.ApiResult;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 知识库上限来自 Nacos 配置：multipart 取 infra 实际值，正文上限取业务配置并可热更。
 * 不启动 Spring、不连 Nacos。
 */
class KnowledgeLimitsTest {

    @Test
    void contentLimitBindsFromConfiguredValueAndDefaultsToTwoMegabytes() {
        KnowledgeProperties defaults = new KnowledgeProperties();
        assertThat(defaults.maxContentBytes()).isEqualTo(2L * 1024 * 1024);
        defaults.validate();

        KnowledgeProperties bound = new KnowledgeProperties();
        Binder binder = new Binder(new MapConfigurationPropertySource(
                Map.of("agentscope.knowledge.max-content-bytes", "3MB")));
        binder.bind("agentscope.knowledge", Bindable.ofInstance(bound));
        bound.validate();
        assertThat(bound.maxContentBytes()).isEqualTo(3L * 1024 * 1024);
    }

    @Test
    void zeroContentLimitIsRejectedByValidation() {
        KnowledgeProperties properties = new KnowledgeProperties();
        properties.setMaxContentBytes(DataSize.ofBytes(0));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("max-content-bytes");
    }

    @Test
    void contentLimitIsAllowedInNacosBusinessConfig() {
        MapPropertySource source = NacosStartupConfigSupport.parseBusinessRefresh(
                "agentscope:\n  knowledge:\n    max-content-bytes: 3MB\n");
        assertThat(source.getProperty("agentscope.knowledge.max-content-bytes")).isEqualTo("3MB");
    }

    @Test
    void limitsExposeMultipartAndConfiguredContentLimit() {
        KnowledgeProperties knowledge = new KnowledgeProperties();
        knowledge.setMaxContentBytes(DataSize.ofMegabytes(3));
        MultipartProperties multipart = new MultipartProperties();
        multipart.setMaxFileSize(DataSize.ofMegabytes(20));
        multipart.setMaxRequestSize(DataSize.ofMegabytes(25));
        KnowledgeController controller = new KnowledgeController(
                mock(KnowledgeAppService.class), mock(AccessAccountGate.class), knowledge, multipart);

        ApiResult<KnowledgeLimits> result = controller.limits();

        assertThat(result.ok()).isTrue();
        assertThat(result.data()).isEqualTo(
                new KnowledgeLimits(20L * 1024 * 1024, 3L * 1024 * 1024));
    }

    @Test
    void multipartOversizeIsMappedToBusinessError() {
        ResponseEntity<ApiResult<Void>> response =
                new AccessExceptionHandler().uploadTooLarge(new MaxUploadSizeExceededException(1024));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().ok()).isFalse();
        assertThat(response.getBody().code()).isEqualTo("BAD_REQUEST");
        assertThat(response.getBody().message()).contains("upload size limit");
    }
}
