package com.zhu.admin.application.prompt;

import com.zhu.semantic.application.prompt.PromptStatusInspector;
import com.zhu.semantic.application.prompt.PromptStatusView;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccess;
import com.zhu.semantic.infrastructure.nacos.NacosPromptAccesses;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 管理进程的 Prompt 状态只读查询：按同样的 Nacos 配置直接读取当前 latest 并校验。
 *
 * <p>管理进程与用户进程是两个独立进程；这里展示的是「Nacos 当前版本（管理端直接读取）」，
 * 不是用户进程内存状态。Nacos 地址为空时返回未配置 + 代码兜底可用。
 */
@Service
public class AdminPromptStatusService {

    private final boolean configured;

    private final NacosPromptAccess access;

    public AdminPromptStatusService(
            @Value("${agentscope.nacos.server-addr:}") String serverAddr,
            @Value("${agentscope.nacos.namespace:}") String namespace,
            @Value("${agentscope.nacos.username:}") String username,
            @Value("${agentscope.nacos.password:}") String password) {
        this.configured = serverAddr != null && !serverAddr.isBlank();
        this.access = configured ? NacosPromptAccesses.open(serverAddr, namespace, username, password) : null;
    }

    /** 4 条纳管 Prompt 的只读状态；不返回模板正文，不抛 Nacos 异常。 */
    public PromptStatusView status() {
        return PromptStatusInspector.inspect(configured, access);
    }

    @PreDestroy
    void shutdown() {
        if (access != null) {
            access.close();
        }
    }
}
