package com.zhu.access.api.dto.knowledge;

/**
 * 知识库上传当前生效的上限。前端据此做上传前校验与提示，不再写死大小。
 *
 * @param maxFileBytes    原始文件上限（字节；取 Spring multipart 实际配置，-1 表示不限）
 * @param maxContentBytes 粘贴文本或抽取后的正文上限（UTF-8 字节）
 */
public record KnowledgeLimits(long maxFileBytes, long maxContentBytes) {
}
