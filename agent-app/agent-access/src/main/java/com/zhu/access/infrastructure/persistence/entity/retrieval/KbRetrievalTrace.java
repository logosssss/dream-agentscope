package com.zhu.access.infrastructure.persistence.entity.retrieval;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * kb_retrieval_trace 的一行：一次 knowledge_search 的详情。
 * hitsJson 存命中列表（标题、片段、路径、向量相似度、rerank 分数），不存查询以外的用户消息。
 */
@TableName("kb_retrieval_trace")
public class KbRetrievalTrace {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String runId;
    private String sessionId;
    private String tenantId;
    private String userId;
    private String agentId;
    private Integer callNo;
    private String queryText;
    private Integer degraded;
    private Long elapsedMs;
    private Integer hitCount;
    private String hitsJson;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }
    public Integer getCallNo() { return callNo; }
    public void setCallNo(Integer callNo) { this.callNo = callNo; }
    public String getQueryText() { return queryText; }
    public void setQueryText(String queryText) { this.queryText = queryText; }
    public Integer getDegraded() { return degraded; }
    public void setDegraded(Integer degraded) { this.degraded = degraded; }
    public Long getElapsedMs() { return elapsedMs; }
    public void setElapsedMs(Long elapsedMs) { this.elapsedMs = elapsedMs; }
    public Integer getHitCount() { return hitCount; }
    public void setHitCount(Integer hitCount) { this.hitCount = hitCount; }
    public String getHitsJson() { return hitsJson; }
    public void setHitsJson(String hitsJson) { this.hitsJson = hitsJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
