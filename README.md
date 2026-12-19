<p align="center">
  <img src="web/public/icon-512.png" width="88" alt="Dream-SaaS" />
</p>

# dream-agentscope

Dream-SaaS 开源仓库：基于 [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) 的多 Agent 平台底座。

同仓提供：

- **用户进程**（`agent-bootstrap`，默认 `8080`）：对话、登录、知识库、附件等业务 API
- **管理进程**（`agent-admin`，默认 `8100`）：租户、额度、工具权限、模型与审计等运维 API（不跑对话；旧审批页已硬删）
- **用户端** `web`、**管理端** `web-admin`

仓库：<https://github.com/logosssss/dream-agentscope>  
在线站点：<https://www.dream-saas.com/>  
默认分支：`main`  
许可证：[Apache-2.0](./LICENSE)

> 根 README 负责「把项目跑起来 + 建立心智模型」。模块边界、接口清单与「还没有」见各子目录 `README.md`。

## 目录

- [项目是什么 / 不是什么](#项目是什么--不是什么)
- [架构鸟瞰](#架构鸟瞰)
- [环境与依赖](#环境与依赖)
- [本地启动（推荐：Nacos）](#本地启动推荐nacos)
- [配置优先级与令牌安全](#配置优先级与令牌安全)
- [前端联调（web / web-admin）](#前端联调web--web-admin)
- [演示种子、额度与公开演示](#演示种子额度与公开演示)
- [测试与门禁](#测试与门禁)
- [二次开发入口](#二次开发入口)
- [可选进阶](#可选进阶)
- [常见启动失败](#常见启动失败)
- [深入阅读](#深入阅读)
- [许可证与贡献](#许可证与贡献)

---

## 项目是什么 / 不是什么

### 已具备（产品能力）

| 能力 | 说明 |
|------|------|
| 密码注册 / 登录 / 退出 | 会话在 Redis；身份只认 `Authorization: Bearer`，不再信请求头里的租户/用户 |
| 智能搭子对话 | 同步 JSON + SSE 流式；HarnessAgent 按请求创建并关闭 |
| 待确认（审批） | 工具决策为 ASK 时出站内确认；用户可批准/拒绝；批准后需手动「重发上一条」 |
| 会话与运行查询 | 会话列表/消息、运行与任务只读查询（本人本租户） |
| 附件 | 上传、列表、下载、停用/恢复；对象可落 local / OSS / S3 / MinIO |
| 知识库 | 建库 / 重命名 / 删库；上传 PDF / DOCX / XLSX / PPTX / HTML 及纯文本（自动抽取正文、切块、向量化）；文档查看全文、编辑（生成新版本）、标题搜索、状态筛选、分页、重试、删除；大小上限由 Nacos 配置（见 [`docs/knowledge-multiformat-落地.md`](./docs/knowledge-multiformat-落地.md)、[`docs/kb-document-management-落地.md`](./docs/kb-document-management-落地.md)） |
| RAG 检索详情与评测 | `/rag` 回答级检索详情：向量相似度 + rerank 分数、命中路径、实时 SSE、历史回放（[`docs/rag-retrieval-details-落地.md`](./docs/rag-retrieval-details-落地.md)）；用户端 `/eval`：数据集/用例管理、后台逐题评测、LLM Judge 四维、Hit@K/MRR、综合分与人工改判（[`docs/rag-eval-落地.md`](./docs/rag-eval-落地.md)） |
| 提示词管理（Nacos Prompt） | 4 条提示词（搭子 / RAG 问答 / 文档问答 / 评测裁判）由 Nacos 控制台 Prompt 管理唯一维护，运行时读 `latest` 热更新、失败/占位符回退代码兜底；管理端「Prompt 状态」只读查看 Nacos 版本与校验结果（[`docs/prompt-nacos-落地.md`](./docs/prompt-nacos-落地.md)） |
| 额度与限流 | 日请求 / token / 费用等；分钟级限流；注册登录也走分钟限流 |
| 数据生命周期 | 删除请求批准后由用户进程真删：会话/消息/附件（含字节）/知识库（含向量）/记忆/凭据硬删，审计与计费行脱敏保留；保留策略按天清理；用户端「账号与数据」页（`/privacy`）可提交并被批准，管理端 `GET /api/admin/deletion-requests` 与用户端列表都能查到执行结果（DONE / FAILED + 执行摘要）；默认关、`dry-run` 默认开 |
| 管理端运维面 | 租户与用户、各类额度、工具目录与权限、模型配置与单价、审计只读、保留策略/调度登记与触发/任务消费、评测登记、账单状态机等（见 `web-admin`；旧审批页已硬删） |
| 微信扫码登录 | 密钥配齐后可用；小程序确认路径不校验 Caller Token（仍校验票与微信 code） |
| 配置中心 | Nacos 双份 yaml：infra 启动一次；业务可热更（白名单 + 非法拒收） |

### 明确不是什么 / 当前不做

- **RocketMQ / `agentscope.task.mode=mq`**：依赖未引入；切到 mq 会启动失败
- **Nacos 服务发现**；**MCP 服务发现**（清单可进用户进程业务配置，companion 已接线；不做把 MCP 当注册中心，见 `docs/mcp-落地.md`）
- **默认不开 Docker 沙箱**（`sandbox.enabled` 默认 false；打开后仅 companion，缺 Store/Docker CLI 硬失败；见 `docs/sandbox-落地.md`）
- **默认不开 Wakeup**（`wakeup.enabled` 默认 false；打开后仅 companion + 进程内 Bus；`POST /api/internal/wakeups` 用 `AGENTSCOPE_WAKEUP_TOKEN`；不做 Inbox / TeamWakeups（调度表由 P9 的触发面消费）；见 `docs/wakeup-落地.md`）
- **infra（连接/密钥）热更新**：改完需重启；只有业务 yaml 可热更
- **管理端账号登录页**：现阶段靠 Admin Token
- **三类任务只有最小实现**：`BACKFILL` 重跑未成功索引的文档（单次上限 100 篇）、`REPORT` 把最近 N 天的 token/金额/运行数/消息数写进审计、`BATCH` 跑一轮保留策略清理；都只做这一件事，没有重试队列、没有报表表、没有按库细化（见 `docs/engineering-p10-task-handlers-落地.md`）
- **删除请求执行需要显式打开**：审批在管理进程改状态，真删在用户进程（`agentscope.lifecycle.enabled`，默认 false、`dry-run` 默认 true），见 `docs/engineering-p6-data-lifecycle-落地.md`
- **保留策略只执行 `action=DELETE`**：ARCHIVE / ANONYMIZE 没有真实管线；按类型清 SESSION / MESSAGE / EVENT / ATTACHMENT 四张表，附件只删表行、不删对象存储字节
- **内置 Web 工具任意外连**：进程侧已 `disableWebTools` / `disableShellTool`；业务样例对 `web_fetch` / `web_search` DENY

---

## 架构鸟瞰

**图真相源**在 [`docs/diagrams/`](./docs/diagrams/README.md)（Mermaid：架构 / 流程 / 链路 / 扩展面）。本节省要点；改图只改图册，避免双写。

| 想看 | 打开 |
| --- | --- |
| 部署拓扑、模块依赖、管理进程边界 | [`architecture.md`](./docs/diagrams/architecture.md)（图 1～3） |
| 登录准入、WEB/API 主路径、落库、ASK 续跑 | [`flows.md`](./docs/diagrams/flows.md)（图 4～8） |
| Middleware、Gateway、Memory、知识检索 | [`chains.md`](./docs/diagrams/chains.md)（图 9～13） |
| MCP / Sandbox / Wakeup 等（默认关或学习面） | [`extensions.md`](./docs/diagrams/extensions.md)（图 14～18） |

要点：

- 用户进程执行 **Flyway**；管理进程**不**跑迁移、不依赖 runtime / access / Harness / 产品模块
- **单用户进程多产品（P3）**：`agent-bootstrap` 唯一用户 App（A1），classpath 挂 `agent-product-*`；长驻 Agent 经 `ProductModuleRegistry` 按 `ProductModule` 契约挂载（echo 仍平台）
- 两进程启动都必须能连上 **MySQL、Redis、Milvus**，否则退出（测试配置可关探测）
- 配了 `NACOS_ADDR` 时，启动必须拉到对应 **infra + 业务** 两份配置，缺一或正文空白则退出
- 额度/占锁等 Redis 失败返回 **503**，不回落内存/MySQL

### 模块表

模块按职责分四层，依赖只能从上层指下层：`agent-app → agent-products → agent-core → agent-platform`（反向依赖由 ArchUnit 的四层规则守着）。

**`agent-platform`（基础层）**

| 路径 | 说明 |
|------|------|
| [`agent-common`](./agent-platform/agent-common/README.md) | 异常、DTO、上下文、令牌比较等 |
| [`agent-readmodel`](./agent-platform/agent-readmodel/README.md) | 多进程共用表的唯一 owner：entity + Mapper + XML（只放数据形状，不含业务规则） |
| [`agent-db`](./agent-platform/agent-db/README.md) | 全仓 Flyway SQL 唯一来源（无业务 Java；仅用户进程迁移） |
| [`agent-vector`](./agent-platform/agent-vector/README.md) | Milvus 集合与检索相关 |
| [`agent-object-store`](./agent-platform/agent-object-store/README.md) | 对象存储抽象（local/OSS/S3/MinIO） |
| [`agent-cache-api`](./agent-platform/agent-cache-api/README.md) | 缓存门面 / 键 / 限流·布隆形状；业务只依赖它 |
| [`agent-cache-redis`](./agent-platform/agent-cache-redis/README.md) | 缓存 Redis 实现（Lettuce + Redisson）；仅 bootstrap/admin 装配 |
| [`agent-state`](./agent-platform/agent-state/README.md) | DistributedStore / 远程工作区状态 |
| [`agent-semantic`](./agent-platform/agent-semantic/README.md) | 语义契约 / api / 共享权限·提示词·目录（不含具体产品实现） |
| [`agent-product-api`](./agent-platform/agent-product-api/README.md) | 产品契约：`ProductModule`（agentId / 工具 / 完成判据 / 装配） |
| [`agent-ops`](./agent-platform/agent-ops/README.md) | 两个进程共用的运营行为：租户/用户目录、额度、待办、附件、删除请求、用量读侧（只碰 readmodel 与 cache-api） |
| [`agent-test-support`](./agent-platform/agent-test-support/README.md) | 测试替身与夹具（`test-jar`，不进部署包） |

**`agent-core`（核心层）**

| 路径 | 说明 |
|------|------|
| [`agent-runtime`](./agent-core/agent-runtime/README.md) | 执行内核：HarnessAgent、中间件、产品缝（`ProductModule`）、工具挂载 |
| [`agent-docs`](./agent-core/agent-docs/README.md) | 文档域：公开阅读、搜索、单篇提问 |

**`agent-products`（产品实现）**

| 路径 | 说明 |
|------|------|
| [`agent-products/`](./agent-products/README.md) | 产品模块聚合；当前 `agent-product-companion`、`agent-product-docs`、`agent-product-rag` |

**`agent-app`（接入与装配）**

| 路径 | 说明 |
|------|------|
| [`agent-access`](./agent-app/agent-access/README.md) | 用户侧 HTTP、身份、额度、聊天接入 |
| [`agent-admin`](./agent-app/agent-admin/README.md) | 管理进程入口 |
| [`agent-bootstrap`](./agent-app/agent-bootstrap/README.md) | 用户进程入口，聚合扫描 `com.zhu` |

**其它**

| 路径 | 说明 |
|------|------|
| [`web`](./web/README.md) | 用户端（介绍页、搭子、附件、知识库等） |
| [`web-admin`](./web-admin/README.md) | 管理端 |
| [`deploy/`](./deploy/) | Nacos / MySQL / Nginx / Milvus 示例 |
| [`docs/release-gate.md`](./docs/release-gate.md) | 开源前/上线前门禁清单 |
| [`docs/cache-落地.md`](./docs/cache-落地.md) | 缓存层窄专题（L1 连接/门面；二期 Wx token、audit 读穿、原语形状） |
| [`docs/wakeup-落地.md`](./docs/wakeup-落地.md) | Wakeup 窄专题（进程内 Bus / 内部 HTTP，默认关） |
| [`docs/sandbox-落地.md`](./docs/sandbox-落地.md) | Sandbox 窄专题（companion Docker，默认关） |
| [`docs/mcp-落地.md`](./docs/mcp-落地.md) | MCP 清单接线（不做服务发现） |

---

## 环境与依赖

| 类别 | 要求 |
|------|------|
| JDK | **21**（仓库根 `mvn`；勿用 JDK 8 的 `JAVA_HOME`） |
| 构建 | Maven 3.6+（与父 POM Spring Boot **3.5.5** 对齐） |
| AgentScope | `2.0.5`（父 POM `agentscope.version`；2.0.x 维护版） |
| Node | 建议 20+；前端包管理器统一 **pnpm**（勿与 npm 混用 lockfile） |
| MySQL | 用户与管理进程共用库；用户进程跑 Flyway |
| Redis | 会话、额度、占锁；额度/占锁等失败返回 **503**，不回落内存/MySQL。**行为以本表与现码为准**；架构长文若仍写「Redis 故障不影响 Agent 主链路 / 额度降级」，视为过时，勿按该句放宽 |
| Milvus | 用户进程连通后创建检索集合；管理进程只探测 |
| Nacos | **推荐**；group=`AGENT_PLATFORM` |
| 模型 | 默认坐标 `dashscope:qwen-plus`；密钥 `DASHSCOPE_API_KEY` 或写在 infra |

端口约定（写死在各自 `application.yml`，不再由 `.env` 的 `SERVER_PORT` 控制）：用户进程应用 `8093`、管理端指标 `8094`；管理进程应用 `8100`、管理指标 `8101`；用户前端 `5173`、管理前端 `5174`。

---

## 本地启动（推荐：Nacos）

### 1. 准备中间件

1. 创建库（可参考 [`deploy/mysql/create-database.sql`](./deploy/mysql/create-database.sql)）。
2. 确保本机可连 MySQL、Redis、Milvus；准备 Nacos（可本机或远程）。
3. 在 Nacos 控制台创建 group **`AGENT_PLATFORM`**，按模板粘贴四份配置（格式 YAML）：

| Data ID | 用途 | 模板 |
|---------|------|------|
| `agent-bootstrap-infra.yaml` | 用户进程连接/密钥（**不热更**） | [`deploy/nacos/agent-bootstrap-infra.yaml`](./deploy/nacos/agent-bootstrap-infra.yaml) |
| `agent-bootstrap.yaml` | 用户进程业务旋钮（**可热更**） | [`deploy/nacos/agent-bootstrap.yaml`](./deploy/nacos/agent-bootstrap.yaml) |
| `agent-admin-infra.yaml` | 管理进程连接/密钥（**不热更**） | [`deploy/nacos/agent-admin-infra.yaml`](./deploy/nacos/agent-admin-infra.yaml) |
| `agent-admin.yaml` | 管理进程业务（白名单可空，正文须非空） | [`deploy/nacos/agent-admin.yaml`](./deploy/nacos/agent-admin.yaml) |

infra 里 **Caller / Admin 令牌请留空**，用环境变量覆盖；**不要**使用 `change-me` / `change-me-caller` / `change-me-admin`（空白或占位串会导致进程拒绝启动，请求也会拒收）。

### 2. 环境变量

```bash
cp .env.example .env
```

至少填写：

| 变量 | 说明 |
|------|------|
| `NACOS_ADDR` | Nacos 地址；**为空则不连 Nacos** |
| `NACOS_NAMESPACE` | 命名空间（可空，视你的 Nacos 而定） |
| `NACOS_USERNAME` / `NACOS_PASSWORD` | Nacos 账号 |
| `AGENTSCOPE_CALLER_TOKEN` | 用户进程调用方令牌（强随机） |
| `AGENTSCOPE_ADMIN_TOKEN` | 管理进程令牌；**必须与 Caller 不同** |
| `DASHSCOPE_API_KEY` | 未写入 infra 时的模型密钥兜底 |

`NACOS_*` 四项必须留在环境变量，不要写进 Nacos 正文。

连接串也可只写在 infra；环境变量仍可覆盖同名项（优先级见下节）。

### 3. 演示租户种子

用户进程首次启动会跑 Flyway。表就绪后执行：

```bash
# 按你的客户端执行，例如：
mysql -u ... -p agentscope < deploy/mysql/seed-demo-tenant-user.sql
```

种子会登记 `demo` 租户与演示额度行；**不会**写入可登录密码，请走注册或微信扫码。

### 4. 启动后端

仓库根目录、JDK 21：

```bash
# 用户进程（Flyway + 业务 API）
mvn -pl :agent-bootstrap -am spring-boot:run

# 另开终端：管理进程（可选，运维 UI 需要）
mvn -pl :agent-admin -am spring-boot:run
```

探活：

```bash
curl -s http://127.0.0.1:8093/health/live
curl -s http://127.0.0.1:8093/health/ready
curl -s http://127.0.0.1:8100/health/live
curl -s http://127.0.0.1:8100/health/ready
```

`ready` 要求 MySQL / Redis / Milvus 可达。

### 5. 无 Nacos 时（短路径）

1. 保持 `NACOS_ADDR` 为空。
2. 打开 [`agent-app/agent-bootstrap/src/main/resources/application.yml`](./agent-app/agent-bootstrap/src/main/resources/application.yml) 文末「无 Nacos 本地兜底」注释块（管理进程对称处理）。
3. 用环境变量提供数据源、Redis、Milvus、Caller/Admin、模型密钥。
4. 仍须保证中间件连通，否则正式启动会退出。

无 Nacos 时没有业务热更；改旋钮需改本地配置并重启。

---

## 配置优先级与令牌安全

### 优先级

**环境变量 > Nacos > 本地 yml**

- **infra**：启动合并一次，**不热更**；改连接/密钥后重启进程
- **业务 yaml**：白名单内键可热更；非法推送拒收并保留上一份；只影响之后新请求
- 允许键见各进程 classpath：`nacos-allowlist.yml`（用户：[`agent-app/agent-bootstrap/.../nacos-allowlist.yml`](./agent-app/agent-bootstrap/src/main/resources/nacos-allowlist.yml)；管理：[`agent-app/agent-admin/.../nacos-allowlist.yml`](./agent-app/agent-admin/src/main/resources/nacos-allowlist.yml)）

### 令牌

| 项 | 规则 |
|----|------|
| 请求头 | `X-Caller-Token` |
| 用户进程期望值 | `agentscope.caller.token` / `AGENTSCOPE_CALLER_TOKEN` |
| 管理进程期望值 | `agentscope.admin.token` / `AGENTSCOPE_ADMIN_TOKEN` |
| 空白 | 除探活等例外路径外全部 401；正式启动（依赖探测开启时）直接失败 |
| 文档占位串 | `change-me*` 等视为不安全：启动失败 + 请求拒收 |
| 用户登录 | 另需 `Authorization: Bearer <session>`；与 Caller Token 不是一回事 |

存活 `/health/live`、就绪 `/health/ready` 不校验 Caller Token。

### 响应头

| 位置 | 头 | 说明 |
|------|----|------|
| 接口响应 | X-Content-Type-Options: nosniff、X-Frame-Options: DENY、Referrer-Policy: strict-origin-when-cross-origin | 由用户进程的 HttpSecurityHeadersFilter 兜底，401 也带 |
| 接口响应 | Content-Security-Policy: default-src 'none'; frame-ancestors 'none'; base-uri 'none' | 接口只回 JSON，不需要任何子资源 |
| 接口响应 | Cache-Control: no-store（仅 /api） | 有令牌回执与个人数据，不允许缓存 |
| 页面响应 | 上述四个 + 页面 CSP + HSTS | 由 Nginx 示例给；页面 CSP 放行 Google Fonts 与行内样式（Tailwind / :style 需要） |

页面 CSP 只在 deploy/nginx/dream-saas.com.conf.example 里，改完记得 `nginx -t && systemctl reload nginx`。
细节与「明确不做」见 [P12 记录](./docs/engineering-p12-security-headers-落地.md)。小程序确认 `POST /api/public/auth/wx/confirm` 不带 Caller Token（仍校验票）。

### 请求号

前端每条请求带 `X-Request-Id`（调用方自己传了就不覆盖），后端把它写进 `agent_run.request_id`，并把同一个号放回响应头。用户报「刚才那轮答错了」时，拿这个号就能定位到那一轮运行（`GET /api/runs/{runId}` 的 `requestId` 字段也是它）。

- 没带请求号的调用（脚本、渠道网关）不会凭空生成，`request_id` 留空。
- 长度超过 64 截断；管理进程不参与。
- 前端把失败文案统一拼成「原因（请求号 xxx）」，用户可以直接把这个号贴给运维。
- 细节与「明确不做」见 [P13 记录](./docs/engineering-p13-request-id-落地.md)。

### 审计归属

执行内核在**调用前**就生成运行号（`Ids.newId()`，不再是执行完从框架消息 id 取），并放进运行时上下文。于是这一轮的审计行（`agent.call` / `agent.call.finish` / `agent.call.error` / `file.write.rejected` / `model.usage`）都带同一个 `run_id` 与会话，`agent_event_audit` 里那两列不再空着。

- 任务类审计（`task.handle` / `task.backfill` / `task.report` / `task.batch`）没有「运行」概念，两列留空。
- 管理端 `GET /api/admin/audits` 可按 `runId` / `sessionId` / `userId` 过滤；`web-admin` 的「审计 → 执行事件」页签就是它。运维拿到请求号先查运行记录，再用运行号看这一轮的中间步骤，见 [P15 记录](./docs/engineering-p15-audit-query-落地.md)。

### 管理端运行记录

`agent_run` / `agent_run_step` 的形状现在归 `agent-readmodel`（两个进程都要读同一张表，不再各写一份），管理端因此能直接看运行：

- `GET /api/admin/runs`：按 `userId` / `sessionId` / `status` 过滤，默认 50 条、最多 100 条；只读，没有重跑或取消。
- `GET /api/admin/runs/{runId}`：一轮的详情，带步骤；找不到回 404。
- `web-admin` 的「运行」页把步骤和同一 `runId` 的审计事件并排显示，报障链路是**请求号 → 运行 → 审计**，见 [P16 记录](./docs/engineering-p16-run-detail-落地.md)。
- 顺带修掉一个真实缺陷：管理进程此前没有导入 readmodel 的 `@MapperScan`，**MySQL 打开时相关 Mapper Bean 全建不起来**；现在 `AdminApplication` 显式导入，并有 `AdminMySqlWiringTest` 守着。

### 常用业务旋钮（示例）

完整默认见 [`deploy/nacos/agent-bootstrap.yaml`](./deploy/nacos/agent-bootstrap.yaml)：

- `agentscope.access.daily-limit` / `per-minute`：日请求与分钟限流（`0` 表示该项不限制；公开演示勿随意放开）
- `agentscope.runtime.model` / `max-iters` / `timeout-seconds` / `max-user-chars` / `max-write-bytes`
- `agentscope.auth.tenant-id`：自助注册进入的租户（须已登记且 `ACTIVE`）
- `agentscope.permission.rules`：MySQL 关闭时的工具权限；打开 MySQL 后以 `tool_permission` 表为准

---

## 前端联调（web / web-admin）

统一使用 **pnpm**（目录内已有 `pnpm-lock.yaml`）。

### 用户端 `web`

```bash
cd web
cp .env.example .env.local   # VITE_CALLER_TOKEN = AGENTSCOPE_CALLER_TOKEN
pnpm install
pnpm dev
```

默认 <http://127.0.0.1:5173>：`/` 介绍页；「开始使用」进入搭子等（未登录会跳转登录/注册）。开发态 Vite 把 `/api`、`/health` 代理到 `8080`。

说明见 [`web/README.md`](./web/README.md)。

### 管理端 `web-admin`

```bash
cd web-admin
cp .env.example .env.local   # VITE_ADMIN_TOKEN = AGENTSCOPE_ADMIN_TOKEN（勿与 Caller 混用）
pnpm install
pnpm dev
```

默认 <http://127.0.0.1:5174>。缺 Token 时顶栏提示且业务操作禁用。说明见 [`web-admin/README.md`](./web-admin/README.md)。

### 线上与本地差异

- **线上用户站点**：构建时**不要**设置 `VITE_CALLER_TOKEN`；由 Nginx `proxy_set_header X-Caller-Token` 代填（示例：[`deploy/nginx/dream-saas.com.conf.example`](./deploy/nginx/dream-saas.com.conf.example)，说明见 [`deploy/nginx/README.md`](./deploy/nginx/README.md)）
- **本地**：可用 `.env.local` 或 Vite 代理；与线上注入方式分开验收

---

## 演示种子、额度与公开演示

1. 执行 [`deploy/mysql/seed-demo-tenant-user.sql`](./deploy/mysql/seed-demo-tenant-user.sql)（含可选 `tenant_quota`）。
2. 公开演示前收紧 Nacos 业务配置中的 `daily-limit` / `per-minute`（模板默认约 `30` / `6`）。
3. 自行轮换 Caller / Admin / 模型密钥；仓库与 Issue 中不要粘贴真实密钥。
4. 注册接口在网关代填 Caller 后对外可达：依赖分钟限流与日额度；生产请再加网关层防护。

---

## 测试与门禁

仓库根目录、JDK 21（用仓库自带的 wrapper，版本已钉住）：

```bash
./mvnw test                                 # 全量单测（Windows: mvnw.cmd test）
./mvnw -Pstrict verify                      # 叠依赖收敛/Java 版本/模块依赖禁令
./mvnw -Pstrict -Dtest=ArchitectureTest,SchemaContractTest,MigrationCatalogTest test   # 只跑边界护栏，秒级
```

常规测试**不**连接真实 Redis / MySQL / Milvus / Nacos（唯一例外是下面那条 Testcontainers 端到端）。surefire 已在父 pom 固定
`-Duser.home=${project.build.directory}/test-home`，所以不用再手工准备 `~/.agentscope`。

前端（`web` / `web-admin` 各自独立）：

```bash
cd web && pnpm install --frozen-lockfile
pnpm lint && pnpm test && pnpm build
```

CI 见 [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)：`boundary`（分层与契约）→ `verify`（全量）→
`frontend`（两个前端各自的 lint / 单测 / 构建）。**`-Pstrict` 的 enforcer 规则是构建期边界**：
`agent-access` 不允许直接依赖 `io.agentscope:*`，业务模块不允许依赖 `com.zhu:agent-cache-redis`。

上线 / 开源前人工门禁见 [`docs/release-gate.md`](./docs/release-gate.md)（自动化全绿 + 固定冒烟路径）。

真 MySQL + 真 Redis 的端到端链路（Flyway → 注册 → 登录 → 附件上传下载 → 落库）在
`agent-app/agent-bootstrap/src/test/java/com/zhu/bootstrap/MySqlRedisE2ETest.java`，靠 Testcontainers 起容器。
本机没有 Docker 时该类自动跳过（`disabledWithoutDocker = true`），所以本地 `mvn test` 仍是绿的；
CI 的 Ubuntu runner 有 Docker，会真跑。`verify` job 之后还有一步会检查四类端到端的 surefire 报告，
**skipped 不为 0 就直接红**——避免「本机跳过、CI 也跳过」的假绿。

对话链路另有一条：`MySqlRedisChatE2ETest` 走 `POST /api/chat`，覆盖单轮、同会话第二轮（`seq` 连续、标题不被覆盖、轮数累加）与执行失败（`agent_run` FAILED、一条气泡都不写、额度不返还），只有执行缝（`ChannelGateway` 的四个执行方法）被替身，
其余全真——身份过滤器、GateChain 的额度与并发、`agent_run` / `chat_message` / `agent_session_meta` 落库、`/api/sessions` 回读。

---

## 二次开发入口

1. 先读目标模块 README 的包表与「还没有」，再改代码。
2. **加工具**：实现产品工具并挂到语义/运行侧目录；权限用 `tool_permission` 或 Nacos `permission.rules`（`ALLOW` / `ASK` / `DENY`）。
3. **改额度 / 限流 / 模型坐标等业务旋钮**：优先改 Nacos 业务 yaml（白名单内），避免把密钥写进可热更文件。
4. **模块边界**：ArchUnit 在 `agent-bootstrap` 测试中约束依赖方向；不要让 access 直接碰 harness，不要让 admin 依赖 runtime。
5. 新增或修改代码按仓库约定写**中文注释**（类/方法说明职责与约束）。

---

## 可选进阶

| 主题 | 入口 |
|------|------|
| 微信扫码 | infra 配 `agentscope.wx.mini.app-id` / `app-secret`；行为见 [`agent-app/agent-access/README.md`](./agent-app/agent-access/README.md) |
| 对象存储 OSS/S3/MinIO | `agentscope.object-store.*`，见 [`agent-platform/agent-object-store/README.md`](./agent-platform/agent-object-store/README.md) |
| OpenTelemetry | infra `agentscope.otel.endpoint`；未配导出地址时 span 丢弃 |
| Nginx 生产代填 Token | [`deploy/nginx/README.md`](./deploy/nginx/README.md) |
| Milvus 旧集合清理 | [`deploy/milvus/drop-legacy-collections.md`](./deploy/milvus/drop-legacy-collections.md) |

默认本地路径只需 **local 对象目录 + DashScope 密钥 + 演示租户**，不必先开微信或云存储。

---

## 常见启动失败

| 现象 | 常见原因 | 怎么处理 |
|------|----------|----------|
| 进程启动即退出，日志含 `agentscope.caller.token is required` / `placeholder` | 令牌空白或仍是 `change-me*` | 换成强随机值，用环境变量覆盖；infra 样例令牌保持空串 |
| 启动退出：`nacos` / 拉配置失败 | 配了 `NACOS_ADDR` 但缺 dataId、group 不对、正文空白 | 检查 `AGENT_PLATFORM` 下四份配置是否齐全且非空 |
| 启动退出：`mysql/redis/milvus is required` | 中间件未起或地址错 | 先保证 `ready` 三依赖；核对 infra / 环境变量 |
| HTTP 401 `caller token is invalid` | 头未带、值不一致、或用了占位串 | 对齐 `X-Caller-Token`；管理端勿误用 Caller |
| 管理端一直 401 / 提示 caller invalid | `AGENTSCOPE_ADMIN_TOKEN` 与用户 Caller 相同或前端填错 | 两者必须不同；`VITE_ADMIN_TOKEN` 只对管理进程 |
| 注册/登录 503「登录暂不可用」 | MySQL 未开或凭证表未迁移 | 确认用户进程 Flyway 成功、库可达 |
| 注册进错租户 / 503 | `agentscope.auth.tenant-id` 指向的租户不存在或非 ACTIVE | 先跑种子或管理端登记租户 |
| 对话额度/限流立刻失败 | `per-minute`/`daily-limit` 过小或 Redis 异常 | 查业务配置与 Redis；Redis 失败应为 503 而非静默放行 |
| 前端能开页但 API 全挂 | 未起后端、代理端口错、本地未配 `VITE_*_TOKEN` | 先 curl 进程 health；核对 Vite 代理与 `.env.local` |
| 线上构建后浏览器无 Caller | 构建时写进了 `VITE_CALLER_TOKEN` 或 Nginx 未代填 | 生产构建不要带该变量；按 nginx 示例代填 |

---

## 深入阅读

| 文档 | 说明 |
|------|------|
| [`docs/INDEX.md`](./docs/INDEX.md) | **文档总索引**（工程调整 P0–P4 / 能力落地 / 门禁 / 手册图册教程 / 参考长文） |
| [`docs/handbook/README.md`](./docs/handbook/README.md) | **仓库内学习手册**（从 0 到深入的索引路径：顺序、问题、检查点） |
| [`docs/diagrams/README.md`](./docs/diagrams/README.md) | **对内图册**（架构 / 流程 / 链路 Mermaid 真相源） |
| [`docs/agentscope-landing-review.md`](./docs/agentscope-landing-review.md) | AgentScope 落地评估（框架用法 vs 工程契约；含指南↔现码漂移表） |
| [`docs/engineering-module-review.md`](./docs/engineering-module-review.md) | 工程 / 模块评估（边界、软退役、测试债；access 防腐分阶段） |
| [`docs/reference/agentscope-architecture-guide.md`](./docs/reference/agentscope-architecture-guide.md) | 架构与工程设计长文（**含历史草案**；冲突时听现码 / 本 README / `docs/*-落地.md`） |
| [`docs/reference/frontend-engineering-plan.md`](./docs/reference/frontend-engineering-plan.md) | 前端方案 |
| [`docs/tutorial/series-plan.md`](./docs/tutorial/series-plan.md) | 系列教程《AgentScope 落地实战》：选题池、进度与双平台发布约定 |

以上偏设计、学习索引与历史口径；**行为以当前代码与各模块 README 为准**。读长文时注意：Agent 状态在 MySQL `DistributedStore`（勿把文中早期 Redis Store 示例当现网）；**不引入 RocketMQ**，`mode=mq` 启动失败（勿按「接口先行、实现后补」去半套接入）。

---

## 许可证与贡献

- 许可证：[Apache License 2.0](./LICENSE)
- 问题与讨论：请到本仓库 **GitHub Issues** 提交（勿在 Issue 中粘贴密钥、Token、内网地址）
- 欢迎 PR。建议流程：Fork → 功能分支 → 改动 → 仓库根目录 `mvn test`（JDK 21）通过 → 发起 PR
- 代码约定：模块边界勿破坏；新增/修改代码写中文注释；不要提交 `.env`、`oss.env`、真实密钥

公开演示与自建部署时，请自行配置额度/限流并轮换密钥。
