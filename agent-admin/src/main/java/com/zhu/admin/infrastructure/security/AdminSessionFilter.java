package com.zhu.admin.infrastructure.security;

import com.zhu.admin.api.dto.auth.AdminPrincipal;
import com.zhu.admin.application.auth.AdminAuthService;
import com.zhu.common.security.CallerTokens;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 管理员会话解析。排在调用方令牌过滤器之前，只负责"认出是谁"，不做拒绝。
 *
 * <p>拒绝交给 {@link AdminCallerTokenFilter}：那里同时认机器令牌和已登录会话，
 * 内部运维脚本（带 X-Caller-Token）与浏览器登录（带 Bearer）两条路都不受影响。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AdminSessionFilter extends OncePerRequestFilter {

    /** 登录接口本身不需要会话。 */
    static final String LOGIN_PATH = "/api/admin/auth/login";

    /** 审计用的操作人请求头。登录身份优先于前端手填。 */
    private static final String OPERATOR_HEADER = "X-Operator-Id";

    private final ObjectProvider<AdminAuthService> auth;

    /** MySQL 关闭时没有会话服务，解析一律跳过。 */
    public AdminSessionFilter(ObjectProvider<AdminAuthService> auth) {
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String path = path(request);
        if (CallerTokens.isHealth(path) || LOGIN_PATH.equals(path)) {
            chain.doFilter(request, response);
            return;
        }
        AdminAuthService service = auth.getIfAvailable();
        String token = BearerTokens.extract(request);
        if (service != null && token != null) {
            service.resolve(token).ifPresent(
                    principal -> request.setAttribute(AdminPrincipal.ATTRIBUTE, principal));
        }
        AdminPrincipal principal = (AdminPrincipal) request.getAttribute(AdminPrincipal.ATTRIBUTE);
        if (principal == null || request.getHeader(OPERATOR_HEADER) != null) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(new OperatorHeaderRequest(request, principal.username()), response);
    }

    /** 用请求 URI 去掉 context path。和调用方令牌过滤器保持同一算法。 */
    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            return uri.substring(context.length());
        }
        return uri;
    }

    /** 把登录身份补成 X-Operator-Id，审计落库就不用前端再传。 */
    private static final class OperatorHeaderRequest extends HttpServletRequestWrapper {

        private final String operator;

        OperatorHeaderRequest(HttpServletRequest request, String operator) {
            super(request);
            this.operator = operator;
        }

        @Override
        public String getHeader(String name) {
            if (OPERATOR_HEADER.equalsIgnoreCase(name)) {
                return operator;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (OPERATOR_HEADER.equalsIgnoreCase(name)) {
                return Collections.enumeration(java.util.List.of(operator));
            }
            return super.getHeaders(name);
        }
    }
}
