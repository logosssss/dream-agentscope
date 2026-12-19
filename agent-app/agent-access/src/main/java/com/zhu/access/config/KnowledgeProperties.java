package com.zhu.access.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 知识库业务配置。键在 Nacos 业务配置 agentscope.knowledge.* 下，可热更（watcher rebind）。
 *
 * <p>原始文件大小由 Nacos infra 的 spring.servlet.multipart.max-file-size / max-request-size
 * 单独管；这里只管正文（粘贴文本与抽取后的正文）。默认 2MB，配置可写 3MB 这类 DataSize 或纯字节数。
 */
@ConfigurationProperties(prefix = "agentscope.knowledge")
public class KnowledgeProperties {

    /** 正文 UTF-8 字节上限。必须为正数。 */
    private DataSize maxContentBytes = DataSize.ofMegabytes(2);

    /** 正文上限。 */
    public DataSize getMaxContentBytes() {
        return maxContentBytes;
    }

    /** 写入正文上限。 */
    public void setMaxContentBytes(DataSize maxContentBytes) {
        this.maxContentBytes = maxContentBytes;
    }

    /** 当前生效的正文上限（字节）。 */
    public long maxContentBytes() {
        return maxContentBytes == null ? -1 : maxContentBytes.toBytes();
    }

    /** Nacos 推送可以语法合法但语义非法；绑定后校验，失败由 watcher 回滚。 */
    public void validate() {
        if (maxContentBytes == null || maxContentBytes.toBytes() < 1) {
            throw new IllegalStateException("agentscope.knowledge.max-content-bytes must be >= 1");
        }
    }
}
