package com.zhu.semantic.application.prompt;

import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.semantic.api.prompt.PromptService;
import com.zhu.semantic.infrastructure.nacos.PromptSource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;
import org.springframework.stereotype.Service;

/**
 * 提示词读取。外部来源失败、缺失或渲染后仍含占位符时，退回调用方给的 fallback。
 * 容器里只能有一个 PromptService。产品域要换存储时替换这个类。
 */
@Service
public class PromptAppService implements PromptService {

    private static final Logger log = Logger.getLogger(PromptAppService.class.getName());

    private final PromptSource source;

    public PromptAppService(PromptSource source) {
        this.source = source;
    }

    /**
     * 先取外部模板：变量先用外部来源的默认值（如 Nacos 变量列表默认值），调用方传入的变量优先覆盖；
     * 再替换 {{变量}}。Nacos 抖动不能让调用失败，也不能把空串交给模型。
     * 替换后仍有 {{...}}（或残留 {{ / }}）时退回 fallback。fallback 本身为空直接拒绝。
     */
    @Override
    public String get(String key, Map<String, String> variables, String fallback) {
        if (fallback == null || fallback.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "prompt fallback is required");
        }
        if (key == null || key.isBlank()) {
            return fallback;
        }
        try {
            Map<String, String> effective = new LinkedHashMap<>(source.defaultVariables(key));
            if (variables != null) {
                effective.putAll(variables);
            }
            String rendered = PromptTemplates.render(source.load(key), effective);
            if (rendered == null || rendered.isBlank()) {
                return fallback;
            }
            if (PromptTemplates.hasPlaceholder(rendered)) {
                log.warning("prompt placeholders incomplete, key=" + key + ", using fallback");
                return fallback;
            }
            return rendered;
        } catch (Exception error) {
            log.warning("prompt fetch failed, key=" + key + ", using fallback");
            return fallback;
        }
    }
}
