package com.zhu.semantic.infrastructure.nacos;

import com.alibaba.nacos.api.ai.model.prompt.Prompt;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * 运行时提示词缓存：启动即订阅纳管的 4 条 Prompt Key（latest），变更事件热刷新缓存。
 *
 * <p>不再使用 Agentscope 的 NacosPromptListener：它把首次未命中缓存成空哨兵且不暴露版本。
 * 本类订阅失败不会缓存失败，下次读取会重试；未命中时保持已订阅状态，后续创建/发布由事件推送更新。
 * 读取只返回模板正文，空白/含占位符的校验由 PromptAppService 统一处理并回退兜底。
 */
public final class NacosPromptCache {

    private static final Logger log = Logger.getLogger(NacosPromptCache.class.getName());

    private final NacosPromptAccess access;
    private final Map<String, Prompt> prompts = new ConcurrentHashMap<>();
    private final Set<String> subscribed = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /** 启动预订阅所有纳管键；访问不可用时只做兜底，不抛错。 */
    public NacosPromptCache(NacosPromptAccess access) {
        this.access = access;
        if (access == null || !access.available()) {
            return;
        }
        for (String key : PlatformPrompt.managedKeys()) {
            ensureSubscribed(key);
        }
    }

    /**
     * 读取某条键当前缓存的模板；不可用、未命中或空白返回 null（调用方走兜底）。
     * 对未成功订阅过的键（包括启动时订阅失败的）会在此重试订阅。
     */
    public String load(String key) {
        if (closed || key == null || key.isBlank() || access == null || !access.available()) {
            return null;
        }
        ensureSubscribed(key);
        Prompt prompt = prompts.get(key);
        if (prompt == null) {
            return null;
        }
        String template = prompt.getTemplate();
        if (template == null || template.isBlank()) {
            return null;
        }
        return template;
    }

    /**
     * 该键模板变量在 Nacos 变量列表里的默认值；未命中/未配置/无变量时返回空 Map。
     * 调用方传入的变量由 PromptAppService 覆盖这里的默认值。
     */
    public Map<String, String> defaults(String key) {
        if (closed || key == null || key.isBlank() || access == null || !access.available()) {
            return Map.of();
        }
        ensureSubscribed(key);
        return NacosPromptAccesses.defaultValues(prompts.get(key));
    }

    private void ensureSubscribed(String key) {
        if (closed || access == null || !access.available() || subscribed.contains(key)) {
            return;
        }
        try {
            Prompt initial = access.subscribe(key, prompt -> apply(key, prompt));
            subscribed.add(key);
            if (initial != null) {
                apply(key, initial);
            }
        } catch (Exception error) {
            // 不缓存失败：下次 load 再试；日志只带 key，不打印模板/口令。
            log.warning("prompt subscribe failed, key=" + key);
        }
    }

    /** null / 空白模板视为移除，避免继续使用旧文案；正常模板替换缓存。 */
    private void apply(String key, Prompt prompt) {
        if (prompt == null || prompt.getTemplate() == null || prompt.getTemplate().isBlank()) {
            prompts.remove(key);
        } else {
            prompts.put(key, prompt);
        }
    }

    /** 进程退出时关闭客户端；重复关闭无副作用。 */
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (access != null) {
            access.close();
        }
    }
}
