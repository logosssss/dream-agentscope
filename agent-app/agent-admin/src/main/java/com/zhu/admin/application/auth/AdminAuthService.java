package com.zhu.admin.application.auth;

import com.zhu.admin.api.dto.auth.AdminLoginResponse;
import com.zhu.admin.api.dto.auth.AdminPrincipal;
import com.zhu.admin.infrastructure.persistence.auth.AdminSessionMapper;
import com.zhu.admin.infrastructure.persistence.auth.AdminUserMapper;
import com.zhu.admin.infrastructure.persistence.entity.auth.AdminSession;
import com.zhu.admin.infrastructure.persistence.entity.auth.AdminUser;
import com.zhu.admin.infrastructure.security.PasswordHasher;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.common.util.UtcTimes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 管理员登录、会话解析与登出。只在 MySQL 打开时创建。
 *
 * <p>会话存库不存 Redis：管理端登录频率极低，库里的行可以登出、可以看历史，
 * 也不会因为 Redis 被清而把人踢出去。令牌明文只在登录响应里出现一次。</p>
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminAuthService {

    /** 用户名与口令错误的统一文案。不区分"账号不存在"和"口令错"。 */
    static final String BAD_CREDENTIALS = "用户名或密码不正确";

    /** 停用账号的文案。登录成功过一次的人看到这句不会泄漏别的账号信息。 */
    static final String DISABLED = "账号已停用，请联系管理员";

    private static final int USERNAME_LIMIT = 64;

    private static final int PASSWORD_LIMIT = 128;

    private static final int IP_LIMIT = 45;

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final AdminUserMapper users;

    private final AdminSessionMapper sessions;

    private final long ttlHours;

    /** 会话有效期按小时配置，默认 12 小时。 */
    public AdminAuthService(
            AdminUserMapper users,
            AdminSessionMapper sessions,
            @Value("${agentscope.admin.session.ttl-hours:12}") long ttlHours) {
        this.users = users;
        this.sessions = sessions;
        this.ttlHours = ttlHours <= 0 ? 12 : ttlHours;
    }

    /**
     * 登录。校验顺序：入参 → 账号 → 停用 → 口令。任一步失败都不写会话。
     */
    public AdminLoginResponse login(String username, String password, String clientIp) {
        String name = username == null ? "" : username.strip();
        if (name.isEmpty() || name.length() > USERNAME_LIMIT
                || password == null || password.isEmpty() || password.length() > PASSWORD_LIMIT) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, BAD_CREDENTIALS);
        }
        AdminUser user = users.findByUsername(name);
        if (user == null || !PasswordHasher.verify(password, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, BAD_CREDENTIALS);
        }
        if (user.getEnabled() == null || user.getEnabled() != 1) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, DISABLED);
        }

        LocalDateTime now = UtcTimes.now();
        // 顺手清过期行，不另建定时任务。
        sessions.purgeExpired(now.minusDays(1));

        String token = PasswordHasher.newToken();
        AdminSession session = new AdminSession();
        session.setTokenHash(PasswordHasher.tokenDigest(token));
        session.setUserId(user.getId());
        session.setClientIp(clientIp == null || clientIp.isBlank()
                ? null : clientIp.substring(0, Math.min(clientIp.length(), IP_LIMIT)));
        session.setExpiresAt(now.plusHours(ttlHours));
        session.setRevoked(0);
        sessions.insert(session);
        users.touchLastLogin(user.getId(), now);

        return new AdminLoginResponse(
                token,
                session.getExpiresAt().format(ISO),
                user.getUsername(),
                displayName(user),
                user.getRole() == null ? "ADMIN" : user.getRole(),
                user.getMustChangePassword() != null && user.getMustChangePassword() == 1);
    }

    /**
     * 解析令牌。过期、作废、账号停用都当作无效，返回空。
     */
    public Optional<AdminPrincipal> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        AdminSession session = sessions.findByTokenHash(PasswordHasher.tokenDigest(token));
        if (session == null || (session.getRevoked() != null && session.getRevoked() == 1)) {
            return Optional.empty();
        }
        if (session.getExpiresAt() == null || session.getExpiresAt().isBefore(UtcTimes.now())) {
            return Optional.empty();
        }
        AdminUser user = users.selectById(session.getUserId());
        if (user == null || user.getEnabled() == null || user.getEnabled() != 1) {
            return Optional.empty();
        }
        return Optional.of(new AdminPrincipal(
                user.getId(),
                user.getUsername(),
                displayName(user),
                user.getRole() == null ? "ADMIN" : user.getRole()));
    }

    /** 登出。令牌不存在也当作成功，避免前端在过期后点退出一直报错。 */
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        sessions.revoke(PasswordHasher.tokenDigest(token));
    }

    /** 显示名空时退回登录名。 */
    private static String displayName(AdminUser user) {
        return user.getDisplayName() == null || user.getDisplayName().isBlank()
                ? user.getUsername() : user.getDisplayName();
    }
}
