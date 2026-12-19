package com.zhu.semantic.infrastructure.nacos;

import java.util.Map;

/**
 * 外部提示词原文。地址为空用缺省实现，配了地址用 Nacos 监听器。
 * 没配到返回 null，不要返回空串。抛错由 PromptService 接住并退回调用方的 fallback。
 */
public interface PromptSource {

    /**
     * @param key 提示词键，例如 prompt.companion.system
     * @return 未渲染的模板；没有这条键时返回 null
     */
    String load(String key);

    /**
     * 该键模板变量在外部来源里的默认值（例如 Nacos Prompt 变量列表的默认值）。
     * 没有默认值或来源不支持变量时返回空 Map；调用方传入的变量优先于这里的默认值。
     */
    default Map<String, String> defaultVariables(String key) {
        return Map.of();
    }
}
