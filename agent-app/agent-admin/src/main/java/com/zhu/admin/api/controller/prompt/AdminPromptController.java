package com.zhu.admin.api.controller.prompt;

import com.zhu.admin.application.prompt.AdminPromptStatusService;
import com.zhu.common.dto.ApiResult;
import com.zhu.semantic.application.prompt.PromptStatusView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端只读「Prompt 状态」：直接读取 Nacos 当前 latest 版本并校验模板是否为静态合法文本。
 * 不提供编辑/发布入口（唯一编辑源是 Nacos 控制台 Prompt 管理）；不返回模板正文。
 */
@RestController
public class AdminPromptController {

    private final AdminPromptStatusService prompts;

    public AdminPromptController(AdminPromptStatusService prompts) {
        this.prompts = prompts;
    }

    @GetMapping("/api/admin/prompts/status")
    public ApiResult<PromptStatusView> status() {
        return ApiResult.ok(prompts.status());
    }
}
