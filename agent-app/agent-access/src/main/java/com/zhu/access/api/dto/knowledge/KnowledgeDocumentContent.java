package com.zhu.access.api.dto.knowledge;

/**
 * 本人某一文档最新一版的完整内容（查看 / 编辑弹窗用）。
 * 正文是入库时抽取后的文本（纯文本 / 页 / 工作表 / 幻灯片标记），不含二进制原件。
 *
 * @param docId     文档标识
 * @param version   版本号
 * @param kbId      所属库
 * @param agentId   归属 Agent
 * @param title     标题
 * @param status    PENDING / PROCESSING / SUCCESS / FAILED / ARCHIVED
 * @param errorMsg  索引失败原因，可空
 * @param content   当前版正文
 * @param createdAt 这一版创建时间，UTC 无时区后缀
 * @param updatedAt 这一版更新时间，UTC 无时区后缀
 */
public record KnowledgeDocumentContent(
        String docId,
        int version,
        String kbId,
        String agentId,
        String title,
        String status,
        String errorMsg,
        String content,
        String createdAt,
        String updatedAt) {
}
