package com.zhu.admin.api.controller.auth;

import com.zhu.admin.api.dto.auth.AdminLoginRequest;
import com.zhu.admin.api.dto.auth.AdminLoginResponse;
import com.zhu.admin.api.dto.auth.AdminPrincipal;
import com.zhu.admin.api.dto.auth.AdminProfile;
import com.zhu.admin.application.auth.AdminAuthService;
import com.zhu.admin.infrastructure.security.BearerTokens;
import com.zhu.common.dto.ApiResult;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端登录入口。登录与登出不占用调用方令牌，其余接口必须已登录。
 */
@RestController
public class AdminLoginController {

    private final ObjectProvider<AdminAuthService> auth;

    /** MySQL 关闭时没有会话服务，登录接口统一报不可用而不是 500。 */
    public AdminLoginController(ObjectProvider<AdminAuthService> auth) {
        this.auth = auth;
    }

    /** 登录。失败统一 200 + ok=false，文案不区分账号还是口令错。 */
    @PostMapping("/api/admin/auth/login")
    public ApiResult<AdminLoginResponse> login(
            @RequestBody(required = false) AdminLoginRequest request,
            HttpServletRequest http) {
        if (request == null || request.username() == null || request.username().isBlank()
                || request.password() == null || request.password().isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请输入用户名和密码");
        }
        return ApiResult.ok(service().login(request.username(), request.password(), clientIp(http)));
    }

    /** 登出。作废当前会话，令牌不存在也返回成功。 */
    @PostMapping("/api/admin/auth/logout")
    public ApiResult<Void> logout(HttpServletRequest http) {
        AdminAuthService service = auth.getIfAvailable();
        if (service != null) {
            service.logout(BearerTokens.extract(http));
        }
        return ApiResult.ok(null);
    }

    /** 当前登录人。会话由过滤器解析好放在请求属性里。 */
    @GetMapping("/api/admin/auth/me")
    public ApiResult<AdminProfile> me(HttpServletRequest http) {
        Object attribute = http.getAttribute(AdminPrincipal.ATTRIBUTE);
        if (!(attribute instanceof AdminPrincipal principal)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "请先登录");
        }
        boolean mustChange = false;
        return ApiResult.ok(new AdminProfile(
                principal.username(), principal.displayName(), principal.role(), mustChange));
    }

    /** 存储没打开时登录不可用，直接报错，不建内存里的假会话。 */
    private AdminAuthService service() {
        AdminAuthService service = auth.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "管理端未开启存储，无法登录");
        }
        return service;
    }

    /** 取来源地址。反向代理后面用 X-Forwarded-For 的第一段。 */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma < 0 ? forwarded.strip() : forwarded.substring(0, comma).strip();
        }
        return request.getRemoteAddr();
    }
}
