package com.zhu.admin.infrastructure.security;

import com.zhu.admin.api.dto.auth.AdminPrincipal;
import com.zhu.common.security.CallerTokens;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 管理进程的准入。两种身份任一通过即可：
 * <ol>
 *   <li>已登录管理员：{@link AdminSessionFilter} 在请求属性里放了 {@link AdminPrincipal}；</li>
 *   <li>机器调用：{@code X-Caller-Token} 与 {@code agentscope.admin.token} 一致，供运维脚本与探针使用。</li>
 * </ol>
 * 两者都没有就 401。排在会话过滤器之后，登录与健康检查不经过这里。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AdminCallerTokenFilter extends OncePerRequestFilter {

    /** 登录接口不需要事先有身份。 */
    private static final String LOGIN_PATH = "/api/admin/auth/login";

    private final String expected;

    /**
     * 令牌来自 agentscope.admin.token（环境变量 AGENTSCOPE_ADMIN_TOKEN）。
     * 正式环境为空时，除存活和就绪外全部拒绝。
     */
    public AdminCallerTokenFilter(@Value("${agentscope.admin.token:}") String expected) {
        this.expected = expected;
    }

    /**
     * 存活、就绪、登录不带身份也能过；已登录的会话直接放行；其余对不上令牌就返回 401。
     */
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
        if (request.getAttribute(AdminPrincipal.ATTRIBUTE) != null) {
            chain.doFilter(request, response);
            return;
        }
        if (!CallerTokens.matches(expected, request.getHeader(CallerTokens.HEADER))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"ok\":false,\"code\":\"UNAUTHORIZED\",\"message\":\"caller token is invalid\",\"data\":null}");
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * 用请求 URI 去掉 context path。servletPath 在测试容器里可能是空的。
     */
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
}
