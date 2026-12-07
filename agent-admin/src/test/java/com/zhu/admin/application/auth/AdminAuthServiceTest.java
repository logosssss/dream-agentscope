package com.zhu.admin.application.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 登录与会话解析的主路径与失败路径。不连数据库，Mapper 全部用桩。
 */
class AdminAuthServiceTest {

    private final AdminUserMapper users = mock(AdminUserMapper.class);

    private final AdminSessionMapper sessions = mock(AdminSessionMapper.class);

    private final AdminAuthService service = new AdminAuthService(users, sessions, 12);

    @Test
    void loginIssuesTokenAndTouchesLastLogin() {
        AdminUser row = user("admin", "Admin#2026-pass", 1);
        when(users.findByUsername("admin")).thenReturn(row);
        when(sessions.insert(any(AdminSession.class))).thenReturn(1);
        when(users.touchLastLogin(any(), any())).thenReturn(1);

        AdminLoginResponse response = service.login(" admin ", "Admin#2026-pass", "117.160.132.162");

        assertThat(response.token()).isNotBlank();
        assertThat(response.username()).isEqualTo("admin");
        assertThat(response.role()).isEqualTo("SUPER_ADMIN");
        assertThat(response.mustChangePassword()).isTrue();
        assertThat(LocalDateTime.parse(response.expiresAt())).isAfter(UtcTimes.now());
        verify(sessions).insert(any(AdminSession.class));
    }

    @Test
    void wrongPasswordAndUnknownUserShareTheSameMessage() {
        when(users.findByUsername("admin")).thenReturn(user("admin", "Admin#2026-pass", 1));
        when(users.findByUsername("ghost")).thenReturn(null);

        assertThatThrownBy(() -> service.login("admin", "nope", "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AdminAuthService.BAD_CREDENTIALS)
                .extracting(error -> ((BusinessException) error).errorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        assertThatThrownBy(() -> service.login("ghost", "nope", "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AdminAuthService.BAD_CREDENTIALS);
    }

    @Test
    void disabledAccountIsRejected() {
        when(users.findByUsername("admin")).thenReturn(user("admin", "Admin#2026-pass", 0));

        assertThatThrownBy(() -> service.login("admin", "Admin#2026-pass", "1.2.3.4"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AdminAuthService.DISABLED);
    }

    @Test
    void expiredSessionResolvesToEmpty() {
        AdminSession session = session(1L, 0, UtcTimes.now().minusMinutes(1));
        when(sessions.findByTokenHash(anyString())).thenReturn(session);

        Optional<AdminPrincipal> principal = service.resolve("any-token");

        assertThat(principal).isEmpty();
    }

    @Test
    void liveSessionResolvesToPrincipal() {
        when(sessions.findByTokenHash(anyString()))
                .thenReturn(session(1L, 0, UtcTimes.now().plusHours(1)));
        when(users.selectById(1L)).thenReturn(user("admin", "Admin#2026-pass", 1));

        Optional<AdminPrincipal> principal = service.resolve("any-token");

        assertThat(principal).isPresent();
        assertThat(principal.get().username()).isEqualTo("admin");
    }

    @Test
    void logoutRevokesTheSession() {
        when(sessions.revoke(anyString())).thenReturn(1);

        service.logout("any-token");

        verify(sessions).revoke(anyString());
    }

    private static AdminUser user(String username, String password, int enabled) {
        AdminUser row = new AdminUser();
        row.setId(1L);
        row.setUsername(username);
        row.setPasswordHash(PasswordHasher.hash(password));
        row.setDisplayName("初始管理员");
        row.setRole("SUPER_ADMIN");
        row.setEnabled(enabled);
        row.setMustChangePassword(1);
        return row;
    }

    private static AdminSession session(long userId, int revoked, LocalDateTime expiresAt) {
        AdminSession row = new AdminSession();
        row.setId(1L);
        row.setUserId(userId);
        row.setTokenHash(PasswordHasher.tokenDigest("any-token"));
        row.setRevoked(revoked);
        row.setExpiresAt(expiresAt);
        return row;
    }
}
