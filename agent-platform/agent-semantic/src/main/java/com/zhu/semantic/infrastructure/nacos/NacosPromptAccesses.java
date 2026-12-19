package com.zhu.semantic.infrastructure.nacos;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.ai.listener.AbstractNacosPromptListener;
import com.alibaba.nacos.api.ai.listener.NacosPromptEvent;
import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.ai.model.prompt.PromptVariable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * 创建 Nacos Prompt 客户端。<p>地址只在这里出现；客户端建不起来时返回不可用实现，
 * 让调用方退回代码兜底而不是让进程退出。地址、口令不写进日志。
 */
public final class NacosPromptAccesses {

    private static final Logger log = Logger.getLogger(NacosPromptAccesses.class.getName());

    /** 单次请求超时，超时后调用方使用兜底，不把对话卡住。 */
    private static final String REQUEST_TIMEOUT_MS = "3000";

    private NacosPromptAccesses() {
    }

    /**
     * 取出 Prompt 变量列表里带默认值的变量（调用方传入的变量会覆盖它们）。
     * 没有 variables 元数据或 defaultValue 为 null 的变量视为未提供默认值。
     */
    public static Map<String, String> defaultValues(Prompt prompt) {
        if (prompt == null || prompt.getVariables() == null || prompt.getVariables().isEmpty()) {
            return Map.of();
        }
        Map<String, String> defaults = new LinkedHashMap<>();
        for (PromptVariable variable : prompt.getVariables()) {
            if (variable != null && variable.getName() != null && !variable.getName().isBlank()
                    && variable.getDefaultValue() != null) {
                defaults.put(variable.getName(), variable.getDefaultValue());
            }
        }
        return defaults;
    }

    /**
     * 按环境变量里的地址/命名空间/账号创建提示词客户端；建不起来时返回 available()=false 的实现。
     */
    public static NacosPromptAccess open(
            String serverAddr, String namespace, String username, String password) {
        if (serverAddr == null || serverAddr.isBlank()) {
            return new Unavailable();
        }
        try {
            Properties properties = new Properties();
            properties.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddr);
            properties.setProperty(PropertyKeyConst.CONFIG_REQUEST_TIMEOUT, REQUEST_TIMEOUT_MS);
            if (namespace != null && !namespace.isBlank()) {
                properties.setProperty(PropertyKeyConst.NAMESPACE, namespace);
            }
            if (username != null && !username.isBlank()) {
                properties.setProperty(PropertyKeyConst.USERNAME, username);
            }
            if (password != null && !password.isBlank()) {
                properties.setProperty(PropertyKeyConst.PASSWORD, password);
            }
            AiService created = AiFactory.createAiService(properties);
            return new NacosAi(created);
        } catch (Exception error) {
            log.warning("prompt client was not started");
            return new Unavailable();
        }
    }

    /** 地址未配置或客户端创建失败时的实现：不访问网络，所有读取都按未命中处理。 */
    private static final class Unavailable implements NacosPromptAccess {

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public Prompt subscribe(String key, Consumer<Prompt> onChange) {
            throw new IllegalStateException("prompt client unavailable");
        }

        @Override
        public Prompt fetch(String key) {
            throw new IllegalStateException("prompt client unavailable");
        }

        @Override
        public void close() {
        }
    }

    /** 真实 Nacos AI 客户端：订阅 latest，变更回调只透传该 Key 的 Prompt。 */
    private static final class NacosAi implements NacosPromptAccess {

        private final AiService ai;

        NacosAi(AiService ai) {
            this.ai = ai;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public Prompt subscribe(String key, Consumer<Prompt> onChange) throws Exception {
            AbstractNacosPromptListener listener = new AbstractNacosPromptListener() {
                @Override
                public void onEvent(NacosPromptEvent event) {
                    if (event == null) {
                        return;
                    }
                    if (key.equals(event.getPromptKey())) {
                        onChange.accept(event.getPrompt());
                    }
                }
            };
            return ai.subscribePrompt(key, null, null, listener);
        }

        @Override
        public Prompt fetch(String key) throws Exception {
            return ai.getPrompt(key);
        }

        @Override
        public void close() {
            try {
                ai.shutdown();
            } catch (Exception error) {
                log.warning("prompt listener shutdown failed");
            }
        }
    }
}
