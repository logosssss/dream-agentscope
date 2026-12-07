package com.zhu.admin.infrastructure.persistence.entity.auth;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * admin_session 的一行。只存令牌摘要，明文令牌不落库。
 */
@TableName("admin_session")
public class AdminSession {

    /** 自增主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 令牌的 SHA-256 十六进制。 */
    private String tokenHash;

    /** admin_user.id。 */
    private Long userId;

    /** 登录来源地址。可空。 */
    private String clientIp;

    /** 过期时间。 */
    private LocalDateTime expiresAt;

    /** 1 已登出或已作废。 */
    private Integer revoked;

    /** 写入时间。库默认当前时间。 */
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Integer getRevoked() {
        return revoked;
    }

    public void setRevoked(Integer revoked) {
        this.revoked = revoked;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
