package com.zhu.access.api.dto.knowledge;

/**
 * 给知识库改名的入参。名称规则同建库。
 *
 * @param name 新名称
 */
public record KnowledgeBaseRenameRequest(String name) {
}
