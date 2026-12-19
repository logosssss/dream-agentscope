package com.zhu.runtime.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhu.runtime.config.AgentRuntimeProperties;
import io.agentscope.core.skill.AgentSkill;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Nacos 只读 Skill 仓库缓存行为：允许清单、TTL 懒刷新、失败保留旧值、明确缺失移除、只读。
 * 用内存 loader 替身，不连 Nacos。
 */
class CachedNacosSkillRepositoryTest {

    private static final String SKILL = "dream-saas-guide";

    @Test
    void fetchesAllowedSkillOnceWithinTtlAndRefreshesAfterTtl() {
        long[] now = {0L};
        LongSupplier clock = () -> now[0];
        AgentRuntimeProperties properties = properties(true, List.of(SKILL), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger version = new AtomicInteger(1);
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            return Optional.of(skill(name, "描述-v" + version.get()));
        };
        CachedNacosSkillRepository repository = new CachedNacosSkillRepository(loader, properties, "dream-agentScope", clock);

        List<AgentSkill> first = repository.getAllSkills();
        assertThat(first).extracting(AgentSkill::getName).containsExactly(SKILL);
        assertThat(first.get(0).getDescription()).isEqualTo("描述-v1");
        assertThat(repository.getAllSkillNames()).containsExactly(SKILL);
        assertThat(repository.skillExists(SKILL)).isTrue();
        assertThat(repository.getSkill(SKILL).getDescription()).isEqualTo("描述-v1");
        assertThat(calls).hasValue(1);

        now[0] = 59_999L;
        version.set(2);
        assertThat(repository.getAllSkills()).extracting(AgentSkill::getDescription).containsExactly("描述-v1");
        assertThat(calls).hasValue(1);

        now[0] = 60_000L;
        assertThat(repository.getAllSkills()).extracting(AgentSkill::getDescription).containsExactly("描述-v2");
        assertThat(calls).hasValue(2);
    }

    @Test
    void disabledOrEmptyAllowlistNeverFetchesAndRemovesCachedSkillImmediately() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(false, List.of(SKILL), 60);
        AtomicInteger calls = new AtomicInteger();
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            return Optional.of(skill(name, "描述"));
        };
        CachedNacosSkillRepository repository =
                new CachedNacosSkillRepository(loader, properties, "dream-agentScope", () -> now[0]);

        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(0);

        properties.getSkills().getNacos().setEnabled(true);
        properties.getSkills().getNacos().setNames(List.of());
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(0);

        properties.getSkills().getNacos().setNames(List.of(SKILL));
        assertThat(repository.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(1);

        // 从允许清单移除：不用等 TTL，下一轮立即不可见，且不会再拉取。
        properties.getSkills().getNacos().setNames(List.of());
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(1);

        properties.getSkills().getNacos().setEnabled(false);
        properties.getSkills().getNacos().setNames(List.of(SKILL));
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test
    void transientFailureKeepsLastKnownGoodAndDoesNotBreakChat() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(SKILL), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> mode = new AtomicReference<>("ok");
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            if ("fail".equals(mode.get())) {
                throw new IllegalStateException("nacos down");
            }
            return Optional.of(skill(name, "缓存内容"));
        };
        CachedNacosSkillRepository repository =
                new CachedNacosSkillRepository(loader, properties, "dream-agentScope", () -> now[0]);

        assertThat(repository.getAllSkills()).hasSize(1);
        mode.set("fail");
        now[0] = 60_000L;
        // 刷新失败：保留上次成功缓存，对话不因 Skill 拉取失败而中断。
        assertThat(repository.getAllSkills()).extracting(AgentSkill::getDescription).containsExactly("缓存内容");
        assertThat(calls).hasValue(2);

        // 失败结果也按 TTL 退避，不会每轮请求都打 Nacos。
        now[0] = 119_999L;
        assertThat(repository.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(2);

        mode.set("ok");
        now[0] = 120_000L;
        assertThat(repository.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(3);
    }

    @Test
    void firstFetchFailureReturnsEmptyAndIsRetriedAfterTtl() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(SKILL), 60);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> mode = new AtomicReference<>("fail");
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            if ("fail".equals(mode.get())) {
                throw new IllegalStateException("nacos down");
            }
            return Optional.of(skill(name, "恢复后内容"));
        };
        CachedNacosSkillRepository repository =
                new CachedNacosSkillRepository(loader, properties, "dream-agentScope", () -> now[0]);

        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(1);
        now[0] = 30_000L;
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(1);

        mode.set("ok");
        now[0] = 60_000L;
        assertThat(repository.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(2);
    }

    @Test
    void explicitMissingRemovesCachedSkillInsteadOfServingStaleContent() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(SKILL), 60);
        AtomicReference<Boolean> present = new AtomicReference<>(true);
        AtomicInteger calls = new AtomicInteger();
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            return present.get() ? Optional.of(skill(name, "旧内容")) : Optional.empty();
        };
        CachedNacosSkillRepository repository =
                new CachedNacosSkillRepository(loader, properties, "dream-agentScope", () -> now[0]);

        assertThat(repository.getAllSkills()).hasSize(1);
        present.set(false);
        now[0] = 60_000L;
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(2);
        // 明确缺失也在 TTL 内不必重复请求；TTL 后再查，仍可恢复。
        now[0] = 90_000L;
        assertThat(repository.getAllSkills()).isEmpty();
        assertThat(calls).hasValue(2);
        present.set(true);
        now[0] = 120_000L;
        assertThat(repository.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(3);
    }

    @Test
    void repositoryIsReadOnlyAndDoesNotExposeUnlistedSkills() {
        long[] now = {0L};
        AgentRuntimeProperties properties = properties(true, List.of(SKILL), 60);
        AtomicInteger calls = new AtomicInteger();
        NacosSkillLoader loader = name -> {
            calls.incrementAndGet();
            return Optional.of(skill(name, "描述"));
        };
        CachedNacosSkillRepository repository =
                new CachedNacosSkillRepository(loader, properties, "dream-agentScope", () -> now[0]);

        assertThat(repository.isWriteable()).isFalse();
        repository.setWriteable(true);
        assertThat(repository.isWriteable()).isFalse();
        assertThat(repository.save(List.of(skill("other", "x")), true)).isFalse();
        assertThat(repository.delete(SKILL)).isFalse();
        assertThat(repository.getSource()).isEqualTo("nacos@dream-agentScope");
        assertThat(repository.getRepositoryInfo().getType()).isEqualTo("nacos");
        assertThat(repository.getRepositoryInfo().getLocation()).isEqualTo("namespace:dream-agentScope");
        assertThat(repository.getRepositoryInfo().isWritable()).isFalse();

        // 不在允许清单里的名字不能通过 getSkill 绕过 allowlist 拉取。
        assertThatThrownBy(() -> repository.getSkill("not-allowed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Skill not found");
        // 仅为允许清单里的 SKILL 拉取过一次；not-allowed 不会触发 loader。
        assertThat(calls).hasValue(1);
    }

    private static AgentRuntimeProperties properties(boolean enabled, List<String> names, long ttlSeconds) {
        AgentRuntimeProperties properties = new AgentRuntimeProperties();
        AgentRuntimeProperties.Nacos nacos = properties.getSkills().getNacos();
        nacos.setEnabled(enabled);
        nacos.setNames(names);
        nacos.setCacheTtlSeconds(ttlSeconds);
        return properties;
    }

    private static AgentSkill skill(String name, String description) {
        return AgentSkill.builder()
                .name(name)
                .description(description)
                .skillContent("---\nname: " + name + "\n---\n\nbody")
                .source("test")
                .build();
    }
}
