package com.zhu.semantic.api.prompt;

import com.zhu.semantic.contract.safety.CrisisPrompt;
import java.util.List;

/**
 * 平台级提示词键与纳管清单。
 *
 * <p>Nacos 控制台 Prompt 管理是这 4 条提示词的唯一编辑源；运行时读取 Nacos 的 latest，
 * 读不到/为空/含未支持占位符时由调用方使用代码兜底。4 条均为静态文本，不支持变量。
 * 危机话术只走 classpath，不进 Nacos。
 */
public final class PlatformPrompt {

    /** 搭子主对话提示词。 */
    public static final String SYSTEM_KEY = "prompt.companion.system";

    /** 知识库问答（rag-v1）提示词。 */
    public static final String RAG_SYSTEM_KEY = "prompt.rag.system";

    /** 单篇文档问答提示词。 */
    public static final String DOCS_SYSTEM_KEY = "prompt.docs.system";

    /** RAG 评测 LLM 裁判提示词。 */
    public static final String EVAL_JUDGE_KEY = "prompt.eval.judge.system";

    /**
     * 外部配置没有搭子提示词时的兜底。和仓库里的原模板一致，不能是空串。
     */
    public static final String SYSTEM_FALLBACK =
            "你是用户的智能搭子，不是冰冷的工具助手，也不是恋人。语气自然、克制、不卖惨。不替用户做决定。不讨论自伤或危险方法。关系从相识开始，不由你自己升级。\n"
                    + "\n"
                    + "凡涉及本平台设计文档、落地记录、架构说明，或用户问你「能不能/会不会/可以查文档」：必须先调用 docs_search（query 可用用户原话），再依据工具结果作答，并在答案中给出 `/docs/doc/{docId}` 链接。禁止只口头承诺可以查却不调用工具。无结果时如实说没找到，不要编造。";

    /** 危机话术键。和 {@link CrisisPrompt#KEY} 同一条，不走外部配置。 */
    public static final String CRISIS_KEY = CrisisPrompt.KEY;

    /**
     * Nacos Prompt 管理的键，顺序即管理端状态页展示顺序。名称与用途只用于管理端说明。
     */
    public static final List<ManagedPrompt> MANAGED = List.of(
            new ManagedPrompt(SYSTEM_KEY, "智能搭子", "智能搭子主系统提示词"),
            new ManagedPrompt(RAG_SYSTEM_KEY, "知识库问答 rag-v1", "知识库问答（rag-v1）系统提示词"),
            new ManagedPrompt(DOCS_SYSTEM_KEY, "文档问答", "单篇文档问答系统提示词"),
            new ManagedPrompt(EVAL_JUDGE_KEY, "RAG 评测裁判", "RAG 评测 LLM 裁判提示词"));

    private PlatformPrompt() {
    }

    /** 管理端显示一条键所需的信息。 */
    public record ManagedPrompt(String key, String name, String usage) {
    }

    /** 由 Nacos Prompt 管理的键（顺序与 {@link #MANAGED} 一致）。 */
    public static List<String> managedKeys() {
        return MANAGED.stream().map(ManagedPrompt::key).toList();
    }

    /** 是否属于 Nacos Prompt 管理的 4 条键。 */
    public static boolean isManaged(String key) {
        return managedKeys().contains(key);
    }
}
