package com.zhu.runtime.infrastructure.agent;

import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.ai.AiFactory;
import com.alibaba.nacos.api.ai.AiService;
import com.alibaba.nacos.api.exception.NacosException;
import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.core.nacos.skill.NacosSkillRepository;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Nacos 只读 Skill 仓库的装配入口（companion 与 RAG 共用）。
 *
 * <p>连接复用用户进程现有的 {@code agentscope.nacos.*}（地址/命名空间/账号口令）；
 * 是否启用、允许清单与缓存 TTL 来自热更的 {@link AgentRuntimeProperties.Skills}。
 * 默认关闭；Nacos 客户端建不起来或拉取失败时只跳过 Skill，不影响对话。
 */
@Component
public class NacosSkillRepositoryProvider implements DisposableBean {

    private static final Logger LOG = Logger.getLogger(NacosSkillRepositoryProvider.class.getName());

    /**
     * 启用 Nacos Skill 时追加到业务提示词后面的通用规则，避免业务提示词里 docs_search 等强规则
     * 让模型忽略系统后续注入的可用技能列表；不绑定具体 Skill 名称，新增允许清单里的 Skill 同样适用。
     */
    public static final String SKILL_USAGE_HINT = """
            ## 可用平台技能（优先加载）
            系统提示末尾的 <available_skills> 列出了当前可用技能。当用户问题与其中某个技能描述匹配（如平台使用指南、接口调用方式、请求头、SSE 事件、知识库/RAG/评测入口等）时，必须先调用 load_skill_through_path 加载对应技能的 SKILL.md，再按技能内容回答；匹配到技能时，不要只用 docs_search 回答这类使用/API 问题（docs_search 用于设计/架构/落地文档检索）。技能内容不足时再结合 docs_search 补充。
            """.strip();

    private static final String REQUEST_TIMEOUT_MS = "3000";

    private final AgentRuntimeProperties properties;

    private final CachedNacosSkillRepository repository;

    private final AiService aiService;

    private final AtomicBoolean unavailableWarned = new AtomicBoolean();

    public NacosSkillRepositoryProvider(
            AgentRuntimeProperties properties,
            @Value("${agentscope.nacos.server-addr:}") String serverAddr,
            @Value("${agentscope.nacos.namespace:}") String namespace,
            @Value("${agentscope.nacos.username:}") String username,
            @Value("${agentscope.nacos.password:}") String password) {
        this.properties = properties;
        String ns = namespace == null || namespace.isBlank() ? "public" : namespace.trim();
        AiService created = null;
        NacosSkillRepository delegate = null;
        if (serverAddr != null && !serverAddr.isBlank()) {
            try {
                Properties clientProps = new Properties();
                clientProps.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddr.trim());
                clientProps.setProperty(PropertyKeyConst.CONFIG_REQUEST_TIMEOUT, REQUEST_TIMEOUT_MS);
                if (namespace != null && !namespace.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.NAMESPACE, ns);
                }
                if (username != null && !username.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.USERNAME, username);
                }
                if (password != null && !password.isBlank()) {
                    clientProps.setProperty(PropertyKeyConst.PASSWORD, password);
                }
                created = AiFactory.createAiService(clientProps);
                delegate = new NacosSkillRepository(created, ns);
            } catch (Exception error) {
                LOG.warning("nacos skill client was not started: " + error.getClass().getSimpleName());
                shutdownQuietly(created);
                created = null;
                delegate = null;
            }
        }
        this.aiService = created;
        NacosSkillRepository finalDelegate = delegate;
        NacosSkillLoader loader = name -> loadFrom(finalDelegate, name);
        this.repository = new CachedNacosSkillRepository(loader, properties, ns);
    }

    /**
     * 只有配置启用且允许清单非空时挂载只读外部仓库；其它情况不改变 Agent 构建。
     * 由 companion 与 RAG 的定制入口调用，echo / docs 不调用。
     */
    public void attach(HarnessAgent.Builder builder) {
        if (builder == null) {
            return;
        }
        AgentRuntimeProperties.Skills skills = properties == null ? null : properties.getSkills();
        AgentRuntimeProperties.Nacos nacos = skills == null ? null : skills.getNacos();
        if (nacos == null || !nacos.isEnabled() || nacos.getNames() == null || nacos.getNames().isEmpty()) {
            return;
        }
        if (aiService == null) {
            if (unavailableWarned.compareAndSet(false, true)) {
                LOG.warning("nacos skill is enabled but client is unavailable; skills skipped");
            }
            return;
        }
        builder.skillRepository(repository);
    }

    /** 配置启用、允许清单非空且 Nacos 客户端可用时才为 true；业务提示词仅在这时追加技能使用规则。 */
    public boolean active() {
        AgentRuntimeProperties.Skills skills = properties == null ? null : properties.getSkills();
        AgentRuntimeProperties.Nacos nacos = skills == null ? null : skills.getNacos();
        return nacos != null
                && nacos.isEnabled()
                && nacos.getNames() != null
                && !nacos.getNames().isEmpty()
                && aiService != null;
    }

    private static Optional<AgentSkill> loadFrom(NacosSkillRepository delegate, String name) {
        if (delegate == null) {
            throw new IllegalStateException("nacos skill client unavailable");
        }
        try {
            return Optional.ofNullable(delegate.getSkill(name));
        } catch (RuntimeException error) {
            if (isNotFound(error)) {
                return Optional.empty();
            }
            throw error;
        }
    }

    /** Nacos 明确不存在/已下线：扩展把它包成 IllegalArgumentException / RuntimeException，但保留 NacosException 链。 */
    private static boolean isNotFound(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof NacosException nacos && nacos.getErrCode() == NacosException.NOT_FOUND) {
                return true;
            }
            if (cause instanceof IllegalArgumentException && cause.getMessage() != null
                    && cause.getMessage().startsWith("Skill not found")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void destroy() {
        shutdownQuietly(aiService);
    }

    private static void shutdownQuietly(AiService aiService) {
        if (aiService == null) {
            return;
        }
        try {
            aiService.shutdown();
        } catch (Exception error) {
            LOG.warning("nacos skill client shutdown failed");
        }
    }
}
