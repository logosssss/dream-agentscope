package com.zhu.runtime.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zhu.product.api.ProductModule;
import com.zhu.runtime.infrastructure.agent.ProductModuleRegistry;
import org.junit.jupiter.api.Test;

/**
 * 通用对话入口对显式 agentId 的准入：echo 探针或已注册产品，其余一律不行。
 */
class ChannelGatewayAgentSupportTest {

    @Test
    void acceptsEchoAndRegisteredProductsOnly() {
        ProductModuleRegistry products = mock(ProductModuleRegistry.class);
        ProductModule rag = mock(ProductModule.class);
        when(products.find("rag-v1")).thenReturn(rag);
        ChannelGateway gateway = new ChannelGateway(null, products, null, null, null, null);

        assertThat(gateway.supportsChatAgent("echo-v1")).isTrue();
        assertThat(gateway.supportsChatAgent("rag-v1")).isTrue();
        assertThat(gateway.supportsChatAgent("ghost-v1")).isFalse();
        assertThat(gateway.supportsChatAgent(" ")).isFalse();
        assertThat(gateway.supportsChatAgent(null)).isFalse();
    }
}
