package com.zhu.runtime.infrastructure.agent;

import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Nacos Skill 只读仓库的缓存层。
 *
 * <p>行为约定（见 docs/nacos-skill-runtime-落地.md / skills 约定修订）：
 * <ul>
 *   <li>只加载 Nacos 业务配置 {@code agentscope.runtime.skills.nacos.names} 允许清单里的 Skill；</li>
 *   <li>每个 Skill 独立缓存，TTL 到期后在下一次 getAllSkills（即下一轮创建 Agent）时懒刷新；</li>
 *   <li>Nacos 暂时失败保留上次成功缓存（没有缓存则跳过该 Skill），不阻断对话；</li>
 *   <li>Nacos 明确 NOT_FOUND/已下线时立即移除旧内容；从允许清单移除时也在下次调用立即移除；</li>
 *   <li>只读：save/delete 不生效，不写用户工作区 skills 目录。</li>
 * </ul>
 */
public final class CachedNacosSkillRepository implements AgentSkillRepository {

    private static final Logger LOG = Logger.getLogger(CachedNacosSkillRepository.class.getName());

    private static final String REPOSITORY_TYPE = "nacos";

    private final NacosSkillLoader loader;

    private final AgentRuntimeProperties properties;

    private final String namespace;

    private final String source;

    private final LongSupplier nowMillis;

    private final Object monitor = new Object();

    /** 允许清单内每个 Skill 的最近检查结果；skill 为 null 表示上次明确缺失或没有可用缓存。 */
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public CachedNacosSkillRepository(
            NacosSkillLoader loader, AgentRuntimeProperties properties, String namespace) {
        this(loader, properties, namespace, System::currentTimeMillis);
    }

    /** 仅测试注入时钟；生产用系统时钟。 */
    CachedNacosSkillRepository(
            NacosSkillLoader loader,
            AgentRuntimeProperties properties,
            String namespace,
            LongSupplier nowMillis) {
        if (loader == null) {
            throw new IllegalArgumentException("skill loader is required");
        }
        if (properties == null) {
            throw new IllegalArgumentException("runtime properties are required");
        }
        this.loader = loader;
        this.properties = properties;
        this.namespace = namespace == null || namespace.isBlank() ? "public" : namespace.trim();
        this.source = REPOSITORY_TYPE + "@" + this.namespace;
        this.nowMillis = nowMillis == null ? System::currentTimeMillis : nowMillis;
    }

    /**
     * 当前允许清单内的 Skill 快照。每次调用先清掉不在清单里的缓存，再按 TTL 懒刷新；
     * 不会把失败抛给 Agent 构建方（框架遇到仓库异常会跳过整个仓库，这里自己降级到单 Skill）。
     */
    @Override
    public List<AgentSkill> getAllSkills() {
        AgentRuntimeProperties.Nacos config = nacosConfig();
        if (config == null || !config.isEnabled()) {
            synchronized (monitor) {
                entries.clear();
            }
            return List.of();
        }
        List<String> names = allowedNames(config);
        if (names.isEmpty()) {
            synchronized (monitor) {
                entries.clear();
            }
            return List.of();
        }
        long ttlMillis = Math.max(1L, config.getCacheTtlSeconds()) * 1000L;
        List<AgentSkill> loaded = new ArrayList<>();
        synchronized (monitor) {
            Set<String> allowed = new LinkedHashSet<>(names);
            entries.keySet().removeIf(name -> !allowed.contains(name));
            long now = nowMillis.getAsLong();
            for (String name : names) {
                Entry entry = entries.get(name);
                if (entry == null || now - entry.checkedAt >= ttlMillis) {
                    entry = refresh(name, entry, now);
                    entries.put(name, entry);
                }
                if (entry.skill != null) {
                    loaded.add(entry.skill);
                }
            }
        }
        return List.copyOf(loaded);
    }

    private Entry refresh(String name, Entry previous, long now) {
        try {
            Optional<AgentSkill> fetched = loader.load(name);
            if (fetched != null && fetched.isPresent() && fetched.get() != null) {
                return new Entry(fetched.get(), now);
            }
            LOG.warning("nacos skill missing or offline, skipped: name=" + name);
            return new Entry(null, now);
        } catch (RuntimeException error) {
            if (previous != null && previous.skill != null) {
                LOG.warning("nacos skill refresh failed, keeping cached skill: name=" + name
                        + ", cause=" + error.getClass().getSimpleName());
                // 刷新失败也记一次检查时间：下个 TTL 再重试，避免 Nacos 故障时每轮请求都阻塞并刷日志。
                return new Entry(previous.skill, now);
            }
            LOG.warning("nacos skill fetch failed, skipped: name=" + name
                    + ", cause=" + error.getClass().getSimpleName());
            return new Entry(null, now);
        }
    }

    @Override
    public AgentSkill getSkill(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Skill name is required");
        }
        for (AgentSkill skill : getAllSkills()) {
            if (name.equals(skill.getName())) {
                return skill;
            }
        }
        throw new IllegalArgumentException("Skill not found: " + name);
    }

    @Override
    public List<String> getAllSkillNames() {
        return getAllSkills().stream().map(AgentSkill::getName).toList();
    }

    @Override
    public boolean skillExists(String skillName) {
        if (skillName == null || skillName.isBlank()) {
            return false;
        }
        return getAllSkills().stream().anyMatch(skill -> skillName.equals(skill.getName()));
    }

    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        return new AgentSkillRepositoryInfo(REPOSITORY_TYPE, "namespace:" + namespace, false);
    }

    @Override
    public String getSource() {
        return source;
    }

    @Override
    public void setWriteable(boolean writeable) {
        // 只读外部仓库：忽略写开关。
    }

    @Override
    public boolean isWriteable() {
        return false;
    }

    @Override
    public boolean save(List<AgentSkill> skills, boolean force) {
        return false;
    }

    @Override
    public boolean delete(String skillName) {
        return false;
    }

    @Override
    public void close() {
        // Nacos 客户端生命周期由 NacosSkillRepositoryProvider 管理。
    }

    private AgentRuntimeProperties.Nacos nacosConfig() {
        AgentRuntimeProperties.Skills skills = properties.getSkills();
        return skills == null ? null : skills.getNacos();
    }

    /** 去重、去空白、保持配置顺序；不信任校验一定先于缓存调用。 */
    private static List<String> allowedNames(AgentRuntimeProperties.Nacos config) {
        List<String> names = config.getNames();
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                unique.add(name.trim());
            }
        }
        return List.copyOf(unique);
    }

    private static final class Entry {
        private final AgentSkill skill;
        private final long checkedAt;

        private Entry(AgentSkill skill, long checkedAt) {
            this.skill = skill;
            this.checkedAt = checkedAt;
        }
    }
}
