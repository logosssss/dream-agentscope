# 管理端登录落地（admin 进程）

> 背景：现网 `/ops/` 与 `/api/admin/` 由 Nginx **代填** `X-Caller-Token`（见 `deploy/nginx/dream-saas-ops.conf.example`），
> 后端那道令牌校验对"任何能访问域名的人"等于没开。本文记录把身份补回应用层的做法。

## 一、为什么不引 Spring Security / JWT

| 方案 | 不选的原因 |
|---|---|
| spring-security starter | 会把现有的 `AdminCallerTokenFilter`、`X-Caller-Token` 机器信道一起卷进过滤链，风险大于收益；本项目风格是自研 `OncePerRequestFilter` |
| JWT（jjwt 等） | 要引入依赖 + 管密钥轮换；管理端登录频率极低，库里一行会话更好审计（可登出、可查历史） |
| 只用 Nginx Basic Auth | 共享口令、无身份、无审计，只适合当"第二层" |

实际做法：**随机不透明令牌 + 会话表 + 两个过滤器**，零新增依赖。

## 二、数据库

`agent-platform/agent-db/src/main/resources/db/migration/V51__admin_user.sql`：

- `admin_user`：`username` 唯一、`password_hash`（`pbkdf2$迭代$盐$哈希`）、`role`、`enabled`、`must_change_password`、`last_login_at`
- `admin_session`：`token_hash`（SHA-256，**不存明文**）、`user_id`、`client_ip`、`expires_at`、`revoked`

> 管理进程 **不跑 Flyway**（`application.yml` 排除了 `FlywayAutoConfiguration`）。
> 迁移随用户进程启动应用，所以**部署顺序必须是先 `-Target user` 再 `-Target admin`**。

## 三、接口契约

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/api/admin/auth/login` | 无 | body `{username,password}`，返回 `{token,expiresAt,username,displayName,role,mustChangePassword}` |
| POST | `/api/admin/auth/logout` | 会话 | 作废当前会话；令牌不存在也返回成功 |
| GET | `/api/admin/auth/me` | 会话 | 当前登录人 |

失败统一 `200 + ok=false`（`AdminExceptionHandler` 既有口径），文案：
- 用户名/口令错：`用户名或密码不正确`（**不区分**账号不存在与口令错）
- 账号停用：`账号已停用，请联系管理员`
- 未登录：`401` 由过滤器直接返回 JSON

令牌有效期：`agentscope.admin.session.ttl-hours`，默认 12 小时。

## 四、过滤器链（顺序很重要）

```
AdminSessionFilter   @Order(HIGHEST_PRECEDENCE)     认人：解析 Bearer → 请求属性 AdminPrincipal，并补 X-Operator-Id
AdminCallerTokenFilter @Order(HIGHEST_PRECEDENCE+1) 准入：属性里有身份 或 X-Caller-Token 匹配 → 放行，否则 401
```

- 白名单：`/health/live`、`/health/ready`、`/api/admin/auth/login`
- **内部运维脚本不受影响**：继续带 `X-Caller-Token` 即可（`remote-verify-ops.sh` 这类不用改）
- 审计操作人：登录后由过滤器补 `X-Operator-Id`，`AdminOperationAuditAdvice` 直接落库成登录名

## 五、初始管理员

启动变量 `AGENTSCOPE_ADMIN_BOOTSTRAP_PASSWORD`（≥12 位），仅在 `admin_user` 为空时创建 `admin` / `SUPER_ADMIN`，并置 `must_change_password=1`。
变量为空时**不建账号**，日志警告一行。创建后应从 `run.env` 移除该密码。

## 六、Nginx 必须同步改（本次未落地，需人工确认）

`/etc/nginx/snippets/dream-agentscope-ops.conf` 里 **删掉** 令牌注入：

```diff
 location /api/admin/ {
     proxy_pass http://127.0.0.1:8100;
     proxy_http_version 1.1;
     proxy_set_header Host $host;
     proxy_set_header X-Real-IP $remote_addr;
     proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
     proxy_set_header X-Forwarded-Proto $scheme;
-    proxy_set_header X-Caller-Token $admin_token;
+    # 不再代填令牌：浏览器必须带 Authorization: Bearer <会话令牌>
     proxy_buffering off;
     proxy_read_timeout 120s;
 }
```

建议同时加第二层（按 IP 白名单或 Basic Auth），把 `/ops/` 也纳入。

## 七、部署与回滚

```powershell
# 1) 先应用迁移（用户进程启动时执行 Flyway）
.\deploy\scripts\agent-deploy.ps1 -Target user
# 2) 再部署管理进程
.\deploy\scripts\agent-deploy.ps1 -Target admin
# 3) 前端（登录页与路由守卫）
cd web-admin; pnpm run build
.\deploy\scripts\web-admin-dist-scp-deploy.ps1
```

回滚：恢复上一版 `admin.jar` 与 `ops` dist；`V51` 的两张新表不影响旧代码（旧代码不读它们），可保留。

## 八、还没做的

- 改密接口（`must_change_password` 目前只做提示）
- 登录失败限流（现在只记审计，不锁账号）
- 会话列表/踢人（表里已有数据，缺管理界面）

## 九、踩坑记录（2026-12-02 首次上线 user 进程）

1. **迁移版本撞号**：新迁移最初命名为 `V29__admin_user.sql`，而仓库里已经有 `V29__attachment.sql`。
   Flyway 抛 `Found more than one migration with version 29`，用户进程启动即失败（8093 全站不可用）。
   修正：改名为 `V51__admin_user.sql`（当时最高版本是 V50）。
2. **改名后仍然失败**：`agent-platform/agent-db/target/classes/db/migration` 里残留旧的 `V29__admin_user.sql`，
   Maven 打包只增量复制、不删旧文件，jar 里同时带 V29 与 V51 → 同样的报错。
   修正：删掉 target 里的残留（或 `mvn clean`）后重新打包。
3. **上线前自检**：新增 `deploy/scripts/check-jar-migrations.py`，上传前跑一次，确认迁移版本唯一：

   `python deploy/scripts/check-jar-migrations.py agent-app/agent-bootstrap/target/agent-bootstrap-0.1.0-SNAPSHOT.jar`

4. **回滚路径（已验证两次，约 60 秒恢复）**：

   `cp -a /opt/dream-agentscope/backup-<ts>/boot.jar /opt/dream-agentscope/boot.jar`
   `bash /tmp/remote-restart-agentscope.sh user`
