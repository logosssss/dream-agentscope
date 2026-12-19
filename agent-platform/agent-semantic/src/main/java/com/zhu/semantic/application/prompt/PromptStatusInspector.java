package com.zhu.semantic.application.prompt;

import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.alibaba.nacos.api.exception.NacosException;
import com.zhu.common.util.UtcTimes;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccess;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccesses;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 管理端 Prompt 状态探测：直接读取 Nacos 当前 latest 并按静态文本规则校验。
 *
 * <p>管理进程与用户进程独立，这里的结果是「Nacos 当前版本（管理端直接读取）」，
 * 不是用户进程内存状态。响应只带版本、来源类别与简短错误，不返回模板正文。
 */
public final class PromptStatusInspector {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private PromptStatusInspector() {
    }

    /** 查 4 条纳管键。access 可为 null 或不可用；不抛错到调用方。 */
    public static PromptStatusView inspect(boolean nacosConfigured, NacosPromptAccess access) {
        LocalDateTime now = UtcTimes.now().truncatedTo(ChronoUnit.MILLIS);
        List<PromptStatusView.Item> items = new ArrayList<>(PlatformPrompt.MANAGED.size());
        for (PlatformPrompt.ManagedPrompt managed : PlatformPrompt.MANAGED) {
            items.add(inspectOne(managed, nacosConfigured, access));
        }
        return new PromptStatusView(nacosConfigured, TIME.format(now), items);
    }

    private static PromptStatusView.Item inspectOne(
            PlatformPrompt.ManagedPrompt managed, boolean nacosConfigured, NacosPromptAccess access) {
        if (!nacosConfigured) {
            return item(managed, "CODE_FALLBACK", "NOT_CONFIGURED", null, "Nacos 未配置");
        }
        if (access == null || !access.available()) {
            return item(managed, "NACOS_ERROR", "FETCH_FAILED", null, "Nacos 客户端不可用");
        }
        try {
            Prompt prompt = access.fetch(managed.key());
            if (prompt == null) {
                return item(managed, "CODE_FALLBACK", "NOT_FOUND", null, "Nacos 中没有这条 Prompt");
            }
            String version = prompt.getVersion();
            String template = prompt.getTemplate();
            if (template == null || template.isBlank()) {
                return item(managed, "CODE_FALLBACK", "BLANK", version, "模板为空");
            }
            String invalid = PromptTemplates.invalidReason(
                    template, NacosPromptAccesses.defaultValues(prompt));
            if (invalid != null) {
                return item(managed, "CODE_FALLBACK", "PLACEHOLDER", version, "模板存在未提供默认值的变量");
            }
            return item(managed, "NACOS", "OK", version, null);
        } catch (Exception error) {
            if (error instanceof NacosException nacos && nacos.getErrCode() == NacosException.NOT_FOUND) {
                return item(managed, "CODE_FALLBACK", "NOT_FOUND", null, "Nacos 中没有这条 Prompt");
            }
            return item(managed, "NACOS_ERROR", "FETCH_FAILED", null,
                    "拉取失败：" + error.getClass().getSimpleName());
        }
    }

    private static PromptStatusView.Item item(
            PlatformPrompt.ManagedPrompt managed,
            String source,
            String validity,
            String version,
            String error) {
        return new PromptStatusView.Item(
                managed.key(), managed.name(), managed.usage(), source, validity, version, error, true);
    }
}
