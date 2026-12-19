# RAG Agent（知识库问答）落地

状态：**已完成**（2026-12-19）

> 目标：在搭子（`companion-v1`）之外增加第二个**对话型** Agent `rag-v1`：
> 只依据用户上传到知识库的文档回答，独立入口 `/rag`，与搭子互不干扰。
> 知识检索和知识库本身已经存在（`knowledge_search` 工具 + `agent-access` 的知识库 API），本次做的是**产品定位与隔离**，不是重造一条 RAG 管线。

## 一、定下来的事

| # | 问题 | 结论 |
|---|------|------|
| 1 | 定位 | **专用「知识库问答」Agent**：非 main，`agentId=rag-v1`，不复用搭子的人设、中间件与记忆 |
| 2 | 知识库来源 | **每个 Agent 自己的库**：建库时归属 `rag-v1`；`knowledge_search` 按 `tenantId+userId+agentId` 过滤，天然隔离，不改库表 |
| 3 | 工具边界 | **只挂 `knowledge_search`**（`echo_text` / `attachment_read` / `docs_search` 一律滤掉）；目录为空时没有工具 |
| 4 | 会话与记忆 | **多轮追问 + 会话持久化**；`disableMemoryTools()` + `disableMemoryHooks()`，不开长期记忆；不调 `disableSessionPersistence()` |
| 5 | 入口 | 左侧 Agent 切换轨新增「知识库问答」→ `/rag`；视图复用 `ChatContainer`，含本 Agent 的会话列表；知识库页建库表单补「归属 Agent」下拉 |
| 6 | 提示词 | 走平台提示词通道：`prompt.rag.system`（Nacos 优先），兜底 `RagPrompt.SYSTEM`；不传变量 |
| 7 | 轮数 | 固定 **4** 轮（`CompletionCriteria(4)`），不新增配置项 |
| 8 | WEB 路由 | WEB 通道接受**显式且已注册**的 `agentId`；空白仍走 main；`docs-v1` 继续拒绝（`DocsAgent.rejectPublicChat`）；未注册标识 `BAD_REQUEST` |
| 9 | 会话隔离 | `agent_session_meta` 加 `agent_id`（V52），会话列表按 Agent 过滤；`chat_message` 不改 |
| 10 | 命名 | 后端 `agent-products/agent-product-rag`、`com.zhu.product.rag.RagProductModule`；前端 `web/src/agents/rag/`，slug `rag`，名「知识库问答」，色 `#0ea5e9`，图标 `Book`（侧栏取名字首字「知」） |

## 二、改动清单

### 后端

| 位置 | 改动 |
|------|------|
| `agent-products/agent-product-rag/` | 新模块：`RagProductModule`（`agentId`、`tools` 过滤、`completion`=4、`promptFallback`、`systemPrompt`、`customize`、`attachTools`）+ `RagPrompt` + 单测 `RagProductModuleTest` |
| `agent-platform/agent-semantic/.../PlatformPrompt.java` | 新增 `RAG_SYSTEM_KEY = "prompt.rag.system"`，`allowedVariables` 登记为「不传变量」 |
| `agent-products/pom.xml`、根 `pom.xml`、`agent-app/agent-bootstrap/pom.xml` | 模块登记、版本管理（`dependencyManagement`）、bootstrap classpath 依赖 |
| `agent-platform/agent-db/.../db/migration/V52__session_agent.sql` | `agent_session_meta` 加 `agent_id`（默认 `companion-v1` 回填）+ 索引 `(tenant_id,user_id,agent_id,last_active_at)` |
| `agent-access` 会话链 | `SessionMeta` 加字段；`SessionMetaMapper.xml` 写入/查询带 `agent_id`；`SessionMetaStore`、`SessionListService`、`SessionIndex`、`SessionTurn.remember` 全部加 `agentId`；缓存键 `session-list:{tenant}:{user}:{agent}`；空 Agent 归 `companion-v1`；`GET /api/sessions?agentId=` 可选，缺省 `companion-v1` |
| `agent-core/agent-runtime/.../AgentExecutor.java` | 新增 `supportsChatAgent(String agentId)`；`ChannelGateway` 实现：`echo-v1` 或 `ProductModuleRegistry.find(agentId) != null` |
| `agent-access/.../ChatAppService.java` | `prepare` 把显式 `request.agentId()`（trim 后）写进 `AgentRequest`；非空先 `DocsAgent.rejectPublicChat` 再 `supportsChatAgent` 校验；空白保持 null（main）；`PreparedTurn` 记会话归属 Agent（显式值或 `semantics.agentId()`）；`SessionTurn.remember` 使用它 |
| `agent-access/.../ApiChatAppService.java` | 会话归属记到显式 agentId，空白归 `semantics.agentId()` |
| `agent-app/agent-bootstrap/src/test/.../ArchitectureTest.java` | 三条层间规则的产品包列表加 `com.zhu.product.rag..`，边界类断言加 `RagProductModule` |

**RagProductModule 装配**：`name("rag")`、`agentId("rag-v1")`、`model(chatModel.resolve(null))`、`sysPrompt(systemPrompt())`、`maxIters(4)`；
`disableWebTools()`、`disableFilesystemTools()`、`disableMemoryTools()`、`disableMemoryHooks()`、`disableSubagents()`；公共项已关 shell、动态技能、压缩与工具结果淘汰；不挂任何自写中间件。

**会话归属的取值**：请求显式给了 `agentId` 就用它；没给取 `ProductSemanticProvider.agentId()`（即 main 产品）；`SessionListService` 对空值再兜底 `companion-v1`。

**与旧约定的关系**：`docs/engineering-p2-product-module-落地.md` 里「WEB 恒走 main」是当时的锁定；本次为支持第二个对话型 Agent，改为「WEB 空白 `agentId` 仍走 main，显式且已注册的标识可按它路由，`docs-v1` 这类专有入口产品继续拒绝」。历史的 P 记录不改写。

### 前端

| 位置 | 改动 |
|------|------|
| `web/src/agents/rag/index.ts`、`views/RagView.vue` | 注册对象 + 视图（会话列表只认 `rag-v1`；`ChatContainer` 默认 WEB `streamPath`，显式 `agentId`）；无待确认/通知/附件 |
| `web/src/platform/registry/types.ts`、`index.ts`、`agents/companion/index.ts` | 注册表加 `knowledgeBase?: boolean`；`ragAgent` 排在搭子后、echo 前；搭子与 rag 打标 `knowledgeBase: true` |
| `web/src/shared/api/session-api.ts` | `listSessions(agentId = 'companion-v1')` → `/api/sessions?agentId=...`；`CompanionView` 与 `ApiConsoleView` 显式传自己的 `AGENT_ID` |
| `web/src/shared/api/knowledge-api.ts`、`platform/knowledge/KnowledgeView.vue` | `createKnowledgeBase(name, agentId?)`；建库表单增加「归属 Agent」下拉（只列 `knowledgeBase` 的 Agent，默认「智能搭子」），提示文案同步 |

### 文档

- 本文；`docs/INDEX.md` 能力落地加一行；根 `README.md` 与 `agent-products/README.md` 的模块表补 `rag`。

## 三、验证（本机 JDK 21，2026-12-19）

- 全仓 `mvn -o -DskipTests test-compile`：通过（24 个 reactor 项目，含新模块与全部测试编译）。
- 全仓 `mvn -o test`：**777 例，0 失败 / 0 错误，7 跳过**（跳过的为需要 Docker 的 Testcontainers 用例）；`agent-admin` 单独 `-am` 跑 67 例同样全绿。
- 定向后端测试（`-pl agent-app/agent-bootstrap -am -Dtest=...`）：
  - `RagProductModuleTest` **7 例**：标识/非 main/4 轮；工具只留 `knowledge_search`；空目录无工具；外部模板优先且键为 `prompt.rag.system`；缺失/无读取口退回兜底；`customize` 的关闭项与「未关会话持久化、未挂中间件」；挂工具只注册 `knowledge_search`。
  - `ChannelGatewayAgentSupportTest` **1 例**：`echo-v1`、已注册产品通过；未知、空白、null 拒绝。
  - `ChatRunTest` **11 例**（新增 4）：WEB 显式 `rag-v1` 写进 `AgentRequest`；空白仍留空但会话归属记主产品；未知 `ghost-v1` → `BAD_REQUEST`；`docs-v1` → `NOT_FOUND` 且不调执行器。
  - `SessionListTest` **5 例**（改）：缓存键含租户与 Agent；空白 Agent 归 `companion-v1`；写 `rag-v1` 的会话只清 rag 的缓存；`SessionTurnTest`、`TurnRecorderTest` 同步新签名并断言记录里带 `agentId`。
  - `ArchitectureTest`、`PromptReleaseTest`、`PromptTemplateCheckTest`、`SessionDetailTest`、`MigrationCatalogTest`、`SchemaContractTest` 等一起通过（该次定向运行合计 52 例，0 失败）。
- `DocsLinkTest` 通过（新文档与 README 链接均可解析；同时修掉了 `docs/reuse-minimal-agent.md` 里指向本地草稿教程的失效链接）。
- 前端：`vue-tsc -b` 通过；`vite build` 通过（约 0.5 秒，产出含 `KnowledgeView` / `ChatContainer` / `CompanionView` / `RagView` 分包）；改动文件的 eslint 通过。
- **未做真实模型调用与真实数据库迁移执行**：真实环境还需按下方步骤手工验证一次。

### 手工验证步骤

1. 用户进程启动时 Flyway 自动跑 `V52__session_agent.sql`（MySQL 会为历史会话回填 `companion-v1`）。
2. 登录 → 「知识库」页：新建一个库，归属选「知识库问答」→ 写入/上传文档 → 等索引状态变成 SUCCESS。
3. 左侧点「知识库问答」（`/rag`）：提问 → 回答应引用 `【来源：标题】`；追问可承接上文；问题超出文档范围时应回答「知识库中未找到相关内容」。
4. 回到搭子：它的会话列表里看不到刚才 rag 的会话；rag 侧也看不到搭子的会话。
5. 可选：在 Nacos 配置 `prompt.rag.system` 模板后重启/重建 Agent，确认提示词生效；不配则用 `RagPrompt.SYSTEM`。

## 四、明确不做

- 不改 `docs-v1`（文档站单篇问答仍走 `/api/docs/...` 专有入口）
- 不另建切块/嵌入/新 collection/新表；复用 `knowledge_search` 与既有知识库
- 不做知识库选择器（按 Agent 全域检索）、附件随消息、审批、危机/人设中间件
- 不做长期记忆；`tool_registry` 的 `knowledge_search` 种子不改（继续全局共享、`ALLOW` 全局）
- 不新增额度维度、不改并发闸；不把 rag 设为 main
- 不做 `prompt.rag.system` 的自动发布；提示词仍在装配时读一次，改后要重启或重建 Agent
- 不做 rag 的特殊错误页/客户端流式适配（沿用通用 SSE 帧与 `ChatContainer`）

## 五、后续可做（不在本次）

- 回答正文按来源做链接/高亮；知识库选择器；附件直读；把 `knowledge_search` 的 `tool_registry.module` 从 `companion` 改成更中性的归属
