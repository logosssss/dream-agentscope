package com.zhu.admin.infrastructure.persistence.entity.auth;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * admin_user 的一行。只放登录凭据与显示信息，不放权限明细。
 */
@TableName("admin_user")
public class AdminUser {

    /** 自增主键。对外只出现在会话行里。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录名。唯一。 */
    private String username;

    /** 口令哈希。格式 pbkdf2$迭代$盐$哈希，不存明文。 */
    private String passwordHash;

    /** 显示名。空串表示没填。 */
    private String displayName;

    /** SUPER_ADMIN / ADMIN / VIEWER。 */
    private String role;

    /** 1 可登录。0 停用。 */
    private Integer enabled;

    /** 1 首次登录后要求改密。 */
    private Integer mustChangePassword;

    /** 上次登录成功时间。 */
    private LocalDateTime lastLoginAt;

    /** 写入时间。库默认当前时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。库默认当前时间。 */
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }

    public Integer getMustChangePassword() {
        return mustChangePassword;
    }

    public void setMustChangePassword(Integer mustChangePassword) {
        this.mustChangePassword = mustChangePassword;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
