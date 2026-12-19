package com.zhu.semantic.infrastructure.nacos;

import java.util.Map;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * 产品提示词读取。只在配了 Nacos 地址时注册，和缺省来源互斥。
 *
 * <p>Nacos 控制台 Prompt 管理是唯一编辑源；启动预订阅纳管键并跟随 latest 热更新，
 * 拉不到由 PromptService 退回调用方给的代码兜底，这里不让进程退出。
 */
@Component
@ConditionalOnExpression("T(org.springframework.util.StringUtils).hasText('${agentscope.nacos.server-addr:}')")
public class NacosPromptSource implements PromptSource, DisposableBean {

    private final NacosPromptCache cache;

    /**
     * 地址、命名空间和账号都来自环境变量；为空就不传对应参数。地址、口令不写进日志。
     */
    public NacosPromptSource(
            @Value("${agentscope.nacos.server-addr:}") String serverAddr,
            @Value("${agentscope.nacos.namespace:}") String namespace,
            @Value("${agentscope.nacos.username:}") String username,
            @Value("${agentscope.nacos.password:}") String password) {
        this.cache = new NacosPromptCache(NacosPromptAccesses.open(serverAddr, namespace, username, password));
    }

    @Override
    public String load(String key) {
        return cache.load(key);
    }

    @Override
    public Map<String, String> defaultVariables(String key) {
        return cache.defaults(key);
    }

    @Override
    public void destroy() {
        cache.close();
    }
}
