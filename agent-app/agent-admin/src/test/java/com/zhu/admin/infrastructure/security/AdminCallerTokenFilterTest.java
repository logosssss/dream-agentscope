package com.zhu.admin.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zhu.admin.api.dto.auth.AdminPrincipal;
import com.zhu.admin.application.auth.AdminAuthService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 管理端准入的四种路径：健康、登录、已登录会话、机器令牌、什么都没有。
 * 这里只测调用方令牌过滤器；会话解析由 AdminSessionFilter 负责，它只放属性不拒绝。
 */
class AdminCallerTokenFilterTest {

    private static final String TOKEN = "admin-token-for-test";

    private final AdminCallerTokenFilter filter = new AdminCallerTokenFilter(TOKEN);

    @Test
    void healthPassesWithoutAnyCredential() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/health/ready");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, passingChain());

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void loginPathPassesWithoutCredential() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/admin/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, passingChain());

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void loggedInSessionPasses() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/tenants");
        request.setAttribute(AdminPrincipal.ATTRIBUTE,
                new AdminPrincipal(1L, "admin", "初始管理员", "SUPER_ADMIN"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, passingChain());

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void callerTokenStillWorks() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/tenants");
        request.addHeader("X-Caller-Token", TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, passingChain());

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void anonymousIsRejectedWithJsonBody() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/tenants");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, passingChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("UNAUTHORIZED");
    }

    private static FilterChain passingChain() {
        return (request, response) -> ((MockHttpServletResponse) response).setStatus(200);
    }
}
