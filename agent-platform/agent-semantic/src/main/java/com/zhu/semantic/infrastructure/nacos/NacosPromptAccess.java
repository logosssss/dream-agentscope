package com.zhu.semantic.infrastructure.nacos;

import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import java.util.function.Consumer;

/**
 * Nacos Prompt 客户端的最小接口：订阅（初始值 + 后续变更推送）与直接读取最新版。
 * 真实实现由 {@link NacosPromptAccesses} 创建；单测可用替身，不连 Nacos。
 */
public interface NacosPromptAccess {

    /** 客户端是否可用（地址配了但客户端没建起来时为 false）。 */
    boolean available();

    /**
     * 订阅某个 Prompt Key 的 latest。返回当前版本（可能为 null）；变更时回调（移除/空白会以 null 或空模板回调）。
     * 抛错表示这次订阅失败，调用方不得缓存失败状态。
     */
    Prompt subscribe(String key, Consumer<Prompt> onChange) throws Exception;

    /** 直接读取当前最新版（管理端状态页用）；没有这条 Prompt 时返回 null 或抛 NOT_FOUND。 */
    Prompt fetch(String key) throws Exception;

    /** 关闭客户端。 */
    void close();
}
