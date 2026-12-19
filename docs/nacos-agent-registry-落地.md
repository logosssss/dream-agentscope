# Nacos Agent 管理（Agent 注册中心）目录登记规划

状态：**一期方案已定，待控制台创建/发布**（2026-12-19）

> 背景：Nacos 控制台 `dream-agentScope` 命名空间的「AI 注册中心 → Agent 管理」显示 0 个 Agent。Nacos 的 Agent 管理是**注册中心/目录**，不负责运行 Agent 应用；要让它有数据，需要把 Agent 的身份、版本、调用定义和地址作为 Agent 资源发布到 Nacos。本次先只做到「能看到并管理我们的 Agent」，不把「可通过 A2A 真正调用」混进一期。

## 一、已确认的决策

| 项 | 结论 |
|---|---|
| 一期验收范围 | 在 `dream-agentScope` 的「Agent 管理」里能看到并管理 `dream-companion`（智能搭子）与 `dream-rag`（知识库问答）的 Agent 条目、版本与声明地址；不要求从控制台或外部真正调用 |
| 纳管 Agent | `dream-companion`（显示名「智能搭子」）、`dream-rag`（显示名「知识库问答」）；`agentName` 用 ASCII，创建后不可改 |
| 协议与内容 | A2A `0.3.0`，`preferredTransport=JSONRPC`，`capabilities.streaming=true`，输入/输出均为 `text`；`dream-companion` 含「日常对话」「平台文档检索」两个 skill，`dream-rag` 含「知识库问答」一个 skill |
| 声明地址 | 预留公网 HTTPS 路径：`https://www.dream-saas.com/api/a2a/companion`、`https://www.dream-saas.com/api/a2a/rag`。**一期只作为 `DECLARED` 声明地址登记，当前尚未实现 A2A 服务，地址不可调用**；后续实现 A2A Server 时沿用这两个路径（Nginx 现有 `/api` 代理可直接复用） |
| 运行端点（`RUNTIME`） | 一期**不注册**。页面中运行端点为空是预期结果；不把 `/api/chat/stream` 或未实现 A2A 的地址伪装成运行端点，避免发现方误以为可调用 |
| 维护方式 | **Nacos 控制台是唯一编辑源**：由管理员在控制台手工创建/发布定义、维护版本；应用启动不做注册/同步，仓库不带发布脚本 |
| 初始版本 / 版本规则 | 初始 `1.0.0`。只有 AgentCard、协议、声明地址、skills 等**调用定义**变化时才基于旧版本建新版本并发布；提示词（Nacos Prompt）、模型、MCP 工具开关仍走各自的 Nacos 配置热更，**不升 Agent 版本** |
| 可见范围 | `PUBLIC`（Nacos 内置默认可见性；命名空间 `dream-agentScope` 做环境隔离；后续 A2A 调用使用独立鉴权） |
| 账号 | 一期继续用现有 Nacos 管理员账号手工操作，不新增账号/权限；二期接入 A2A 运行端点自动注册时，再建最小权限应用账号（仅 `dream-agentScope` 所需读/端点写权限） |
| 交付物 | 本文档 + 两份 AgentCard JSON 模板（`docs/nacos-agent-cards/`）；不改运行时代码、不部署 |

> 注意：**Agent 管理** 管的是可调用 Agent 的目录、版本和端点；**AgentSpec 管理** 管的是可分发的规范包，两者不是一套东西。本次不创建 AgentSpec。

## 二、AgentCard 模板

- 智能搭子： [dream-companion.agent-card.json](./nacos-agent-cards/dream-companion.agent-card.json)
- 知识库问答： [dream-rag.agent-card.json](./nacos-agent-cards/dream-rag.agent-card.json)

两份 JSON 的 `name`/`version` 必须与外层 Agent 定义保持一致；`url` 与 `DECLARED` 端点一致。控制台「从已知协议导入」可直接粘贴完整 AgentCard；导入预览时核对名称、版本和接口地址。

## 三、控制台操作步骤（一期）

1. 使用现有 Nacos 管理员账号登录控制台，左上角命名空间选 **`dream-agentScope`**；进入「AI 注册中心 → Agent 管理」。
2. 点击「创建 Agent」→ 选择「从已知协议导入」（或「全新创建」），分别导入：
   - `dream-companion`：粘贴 [dream-companion.agent-card.json](./nacos-agent-cards/dream-companion.agent-card.json) 的完整 JSON；
   - `dream-rag`：粘贴 [dream-rag.agent-card.json](./nacos-agent-cards/dream-rag.agent-card.json) 的完整 JSON。
3. 在导入预览中核对：`name` 为 `dream-companion` / `dream-rag`，`version=1.0.0`，`url` 为预留的 `/api/a2a/...` 地址，`preferredTransport=JSONRPC`。如控制台提供目录元数据字段：显示名称填「智能搭子」/「知识库问答」，描述按 AgentCard 或自行补充中文描述，业务标签可填 `dream-saas` 等。
4. 保存草稿 → 检查版本内容（调用接口/声明地址/端点来源顺序）→ **提交审核**（未配置审核流程时提交后直接上线；若进入 `reviewed`，再执行「发布」）→ 确认最终状态为 **online / 已上线**，且 `latest` 指向 `1.0.0`。
5. 刷新「Agent 管理」列表，应出现两条 Agent；点进详情核对：
   - 版本：`1.0.0` 已上线 / 为最新；
   - 调用接口：A2A 0.3.0 AgentCard，声明地址为 `https://www.dream-saas.com/api/a2a/companion` / `https://www.dream-saas.com/api/a2a/rag`；
   - 运行端点：**为空**（一期如此；原因是尚未注册运行时端点）。

> 不要填写 `/api/chat/stream` 等现有业务接口作为 A2A 声明地址；也不要手工创建 `RUNTIME` 端点。当前声明地址只是给后续 A2A Server 预留的稳定地址，发现方现在拨打会失败，这在一期已确认接受。

## 四、一期验收清单

- [ ] `dream-agentScope` → Agent 管理列表能看到 `dream-companion`、`dream-rag` 两条（显示名可读）。
- [ ] 两条 Agent 都有 `1.0.0` 且状态为已上线/online，`latest` 指向 `1.0.0`。
- [ ] 两条 AgentCard 的声明地址分别是 `/api/a2a/companion`、`/api/a2a/rag`，协议/传输/流式能力与模板一致。
- [ ] 运行端点为空；没有把未实现的地址注册成 `RUNTIME` 端点。
- [ ] 不会因为修改 Prompt/模型配置而去升 Agent 版本（保持 1.0.0，直到调用定义变更）。
- [ ] 不创建 AgentSpec；不修改 Nacos 账号/权限；不改应用代码。

## 五、二期路线（本次不实施，供排期）

真正可调用时再启动二期，建议按以下顺序：

1. **最小 A2A Server**：在 `agent-bootstrap` 增加 `/api/a2a/companion`、`/api/a2a/rag` 的 A2A 服务端能力（本地仓库已有 `agentscope-a2a-spring-boot-starter`，需对齐项目 AgentScope 2.0.5 版本）；桥接到现有 `ChatAppService` / RAG runtime，保持现有会话、配额、运行记录与安全闸门。
2. **A2A 入口鉴权与配额**：为 A2A 调用定义独立凭据/租户映射，不能绕过现有登录与配额；走 Nginx `/api` 代理暴露 HTTPS 地址。
3. **专用 Nacos 应用账号**：只授予 `dream-agentScope` 所需读取与端点写入权限，使用环境变量注入，不进 Nacos 明文。
4. **自动注册**：应用启动时用 `AiService.agent()` 同步定义（或显式版本发布），再调用 `registerAgentEndpoints` 注册 `RUNTIME` 端点并维持心跳；退出时 `deregisterAgentEndpoints` 注销。版本/覆盖策略届时另定。
5. **发现与调用验证**：用 RAD 客户端在 `dream-agentScope` 搜索/发现 Agent，检查健康端点并实际 A2A 调用拿到回答；再考虑接入 AgentSpec/更多消费方。

## 六、参考

- Nacos 官方文档：[Agent 管理](https://nacos.io/docs/latest/manual/user/ai/agent-registry/)
- Nacos 官方文档：[RAD 接入指南](https://nacos.io/docs/latest/manual/user/ai/rad-discovery/)
