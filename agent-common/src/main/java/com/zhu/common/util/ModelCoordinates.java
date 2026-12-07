package com.zhu.common.util;

/**
 * 模型坐标（{@code provider:model}，例如 {@code dashscope:qwen-plus}）的拼装。
 *
 * <p>这个冒号是跨进程约定：用户进程按租户读出启用配置后拼坐标，管理进程登记时拼同一个字符串，
 * {@code model_price} 与 {@code token_usage} 里存的也是它。写死在两处就会漂——一处改了另一处没改，
 * 取价按 A 查、登记按 B 存，最后表现为「金额记 0」这类查不出来的错。
 *
 * <p>只收「拼」这一侧：解析由框架按自己的规则做（允许只写模型名），这里不重复实现。
 */
public final class ModelCoordinates {

    /** 提供商与模型之间的分隔符。改它等于改数据格式，价目表与用量表都要跟着迁。 */
    public static final char SEPARATOR = ':';

    private ModelCoordinates() {
    }

    /**
     * 拼一个坐标。
     *
     * @param provider 提供商，例如 {@code dashscope}
     * @param model    模型名，例如 {@code qwen-plus}
     * @return {@code provider:model}
     * @throws IllegalArgumentException 任一端为空或空白——宁可当场失败，也不落一个 {@code "dashscope:"} 半截值
     */
    public static String of(String provider, String model) {
        if (blank(provider) || blank(model)) {
            throw new IllegalArgumentException("model coordinate needs both provider and model");
        }
        return provider.trim() + SEPARATOR + model.trim();
    }

    /** 空值与纯空白都算没给。 */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
