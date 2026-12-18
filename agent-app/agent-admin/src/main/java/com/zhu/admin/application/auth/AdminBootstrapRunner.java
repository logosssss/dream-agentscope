package com.zhu.admin.application.auth;

import com.zhu.admin.infrastructure.persistence.auth.AdminUserMapper;
import com.zhu.admin.infrastructure.persistence.entity.auth.AdminUser;
import com.zhu.admin.infrastructure.security.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 首次启动时建一个管理员账号，避免"登录页装好了却没人能进"。
 *
 * <p>口令只从环境变量 {@code AGENTSCOPE_ADMIN_BOOTSTRAP_PASSWORD} 取，不写进代码、配置或镜像。
 * 变量为空时**不建账号**，只打一行警告；已有账号时不动它，改密走后续管理功能。</p>
 */
@Component
@Order(1)
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    /** 初始账号的登录名。 */
    static final String BOOTSTRAP_USERNAME = "admin";

    /** 初始口令最短长度。太短的初始口令等于没有门槛。 */
    static final int MIN_LENGTH = 12;

    private final AdminUserMapper users;

    private final String bootstrapPassword;

    public AdminBootstrapRunner(
            AdminUserMapper users,
            @Value("${AGENTSCOPE_ADMIN_BOOTSTRAP_PASSWORD:}") String bootstrapPassword) {
        this.users = users;
        this.bootstrapPassword = bootstrapPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (bootstrapPassword == null || bootstrapPassword.isBlank()) {
            log.warn("未设置 AGENTSCOPE_ADMIN_BOOTSTRAP_PASSWORD，跳过初始管理员创建；"
                    + "没有账号时无法登录管理端");
            return;
        }
        if (bootstrapPassword.length() < MIN_LENGTH) {
            log.warn("AGENTSCOPE_ADMIN_BOOTSTRAP_PASSWORD 短于 {} 位，拒绝创建初始管理员",
                    MIN_LENGTH);
            return;
        }
        if (users.findByUsername(BOOTSTRAP_USERNAME) != null) {
            log.info("初始管理员已存在，不改动口令");
            return;
        }
        AdminUser row = new AdminUser();
        row.setUsername(BOOTSTRAP_USERNAME);
        row.setPasswordHash(PasswordHasher.hash(bootstrapPassword));
        row.setDisplayName("初始管理员");
        row.setRole("SUPER_ADMIN");
        row.setEnabled(1);
        row.setMustChangePassword(1);
        users.insert(row);
        log.warn("已创建初始管理员 admin，请登录后立即修改口令，并从环境变量里移除该密码");
    }
}
