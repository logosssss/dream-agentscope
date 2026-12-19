package com.zhu.semantic.application.prompt;

import java.util.List;

/**
 * 管理端只读的 Prompt 状态（管理进程直接读取 Nacos 最新版后校验，不代表用户进程内存）。
 *
 * @param nacosConfigured 管理进程是否配置了 Nacos 地址
 * @param checkedAt       本次查询时间（UTC，无时区后缀）
 * @param items           4 条纳管 Prompt 的状态，顺序同 PlatformPrompt.MANAGED
 */
public record PromptStatusView(boolean nacosConfigured, String checkedAt, List<Item> items) {

    public PromptStatusView {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 单条 Prompt 状态。
     *
     * @param key               Nacos Prompt Key
     * @param name              管理端展示名
     * @param usage             用途说明
     * @param source            NACOS（有且合法）/ CODE_FALLBACK（未配置、未找到或不合法）/ NACOS_ERROR（拉取失败）
     * @param validity          OK / NOT_CONFIGURED / NOT_FOUND / BLANK / PLACEHOLDER / FETCH_FAILED
     * @param nacosVersion      Nacos 当前 latest 版本号，读不到时为 null
     * @param error             简短错误类别（不含模板正文），正常时为 null
     * @param fallbackAvailable 代码兜底是否可用（4 条恒为 true）
     */
    public record Item(
            String key,
            String name,
            String usage,
            String source,
            String validity,
            String nacosVersion,
            String error,
            boolean fallbackAvailable) {
    }
}
