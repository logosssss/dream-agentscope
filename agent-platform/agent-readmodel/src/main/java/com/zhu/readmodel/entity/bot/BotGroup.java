package com.zhu.readmodel.entity.bot;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** bot_group 一行：群白名单。 */
@TableName("bot_group")
public class BotGroup {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String channel;
    private String botId;
    private String externalGroupId;
    private String name;
    private String defaultActorExternalUserId;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getBotId() { return botId; }
    public void setBotId(String botId) { this.botId = botId; }
    public String getExternalGroupId() { return externalGroupId; }
    public void setExternalGroupId(String externalGroupId) { this.externalGroupId = externalGroupId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDefaultActorExternalUserId() { return defaultActorExternalUserId; }
    public void setDefaultActorExternalUserId(String defaultActorExternalUserId) { this.defaultActorExternalUserId = defaultActorExternalUserId; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
