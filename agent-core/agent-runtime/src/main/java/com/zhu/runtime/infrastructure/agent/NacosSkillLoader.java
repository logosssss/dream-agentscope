package com.zhu.runtime.infrastructure.agent;

import io.agentscope.core.skill.AgentSkill;
import java.util.Optional;

/**
 * 从 Nacos 读取一个 Skill 的最小缝。缓存层只关心：取到了、明确不存在、还是暂时失败。
 * 明确不存在（NOT_FOUND / 已下线）返回 empty，暂时失败（网络、超时、解析异常等）抛异常。
 */
@FunctionalInterface
public interface NacosSkillLoader {

    /**
     * @param skillName Nacos Skill 名称
     * @return 取到的 Skill；Nacos 明确不存在/已下线时返回 {@link Optional#empty()}
     */
    Optional<AgentSkill> load(String skillName);
}
