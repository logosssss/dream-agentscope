package com.zhu.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 模型坐标：拼出来的字符串两边一致才算对。
 *
 * <p>这条测试守的是跨进程约定——用户进程读配置拼坐标、管理进程登记拼坐标、价目表按它存。
 * 分隔符或去空白规则一改，取价就会与登记对不上，表现为金额记 0。
 */
class ModelCoordinatesTest {

    /** 正常拼装：中间一个冒号，两端去空白。 */
    @Test
    void joinsProviderAndModel() {
        assertThat(ModelCoordinates.of("dashscope", "qwen-plus")).isEqualTo("dashscope:qwen-plus");
        assertThat(ModelCoordinates.of("  dashscope ", " qwen-plus  ")).isEqualTo("dashscope:qwen-plus");
    }

    /** 分隔符是公开常量，别处按它判断会话/配置文件时不会写错。 */
    @Test
    void separatorIsPartOfTheContract() {
        assertThat(ModelCoordinates.SEPARATOR).isEqualTo(':');
        assertThat(ModelCoordinates.of("a", "b")).isEqualTo("a" + ModelCoordinates.SEPARATOR + "b");
    }

    /** 任一端缺了就当场失败，不落 "dashscope:" 这种半截值。 */
    @Test
    void rejectsMissingHalf() {
        assertThatThrownBy(() -> ModelCoordinates.of(null, "qwen-plus"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ModelCoordinates.of("dashscope", "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ModelCoordinates.of("", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
