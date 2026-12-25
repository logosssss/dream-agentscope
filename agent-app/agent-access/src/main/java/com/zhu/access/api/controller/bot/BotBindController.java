package com.zhu.access.api.controller.bot;

import com.zhu.access.application.bot.BindCodeView;
import com.zhu.access.application.bot.BotBindService;
import com.zhu.access.application.bot.BotBindingView;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.dto.ApiResult;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** 用户端 Bot 绑定管理：生成一次性绑定码、查看/解绑自己的绑定。 */
@RestController
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotBindController {

    private final BotBindService bindings;

    public BotBindController(BotBindService bindings) {
        this.bindings = bindings;
    }

    @PostMapping("/api/bot/bind-codes")
    public ApiResult<BindCodeView> generate() {
        return ApiResult.ok(bindings.generate(tenantId(), UserContext.get()));
    }

    @GetMapping("/api/bot/bindings")
    public ApiResult<List<BotBindingView>> list() {
        return ApiResult.ok(bindings.list(tenantId(), UserContext.get()));
    }

    @DeleteMapping("/api/bot/bindings/{id}")
    public ApiResult<Boolean> unbind(@PathVariable long id) {
        return ApiResult.ok(bindings.unbind(tenantId(), UserContext.get(), id));
    }

    private static String tenantId() {
        String tenant = TenantContext.get();
        return tenant == null ? "" : tenant;
    }
}
