# 复用：只借 AgentScope 框架能力的最小落法

状态：**已完成**

> 背景：本项目 3.77 万行主代码里，真正跟 AgentScope 打交道的只有 `agent-core/agent-runtime` 的 6.8k 行
> 与两个产品（companion / docs），其余是平台能力（鉴权、租户、额度、审计、后台、文档站）。
> 「下个项目想用 AgentScope 的能力」不该整仓搬。本文锁定 **D（只借鉴）+ A（用框架默认能力）** 的最小落法，
> 可运行示例在 [`samples/minimal-agent/`](../samples/minimal-agent/README.md)。

## 一、定了什么

- **只借鉴（D）**：不把本仓库当依赖引，也不把 19 个模块打包成 SDK。
- **用框架默认（A）**：`HarnessAgent.Builder` 自带的能力（记忆 `MemoryConfig`、压缩、工具结果淘汰、
  动态技能、子代理、`permissionContext` 的无条件权限）**直接开**，不挂本项目那 8 个自研中间件。

本仓库的做法是相反的：`HarnessAgentFactory.configureCommon` 里 `disableCompaction()`、
`disableToolResultEviction()`、`disableMemoryHooks()`、`disableDynamicSkills()`、
`disableDynamicSubagents()`、`disableShellTool()` 全关掉，再挂 `CompanionMiddlewareChain` 的八个中间件。
那些中间件服务的是「陪聊产品的危机/人设/审计」需求，不是 AgentScope 的通用用法。

## 二、抄什么、不抄什么

| 从 `agent-core/agent-runtime` 抄 | 不抄（原因） |
| --- | --- |
| `HarnessAgent.builder()` 的五个调用：`name / agentId / sysPrompt / model / toolkit` | 六个 `disable*`：那是本仓库关掉框架默认的动作，新项目直接用默认 |
| `model("dashscope:qwen-plus")` 的写法（`agentscope-extensions-model-dashscope` 的 SPI 注册，读 `DASHSCOPE_API_KEY`） | `CompanionMiddlewareChain` + 8 个中间件（危机/人设/审批/写文件限额，绑业务语义） |
| `@Tool` + `@ToolParam` 写工具、`Toolkit.registerTool` 注册一次 | `ProductModule` / `ProductModuleRegistry`（多产品才需要） |
| `AgentEvent` → `text_block_delta`（追加）/ `agent_result`（替换）两帧的语义 | `approvals` 权限链 / `PendingAskFacade` / 审批表与接口（有 ASK 需求才上，见 `permission-gate-落地.md`） |
| Spring MVC 返回 `Flux<ServerSentEvent>` 即可流式（`ServerSentEvent` 在 spring-web，不用引 WebFlux） | `ChannelGateway`、`CoupleRunGuard` 等平台闸门、`agent-readmodel` 表、Nacos 配置 |

## 三、示例是什么

`samples/minimal-agent/` 是一个**独立 Maven 工程**（不在根 `pom.xml` 的 `<modules>` 里，复制目录即可用）：
`MinimalApplication` + `AgentConfig` + `DemoTool` + `SseFrames` + `SseController` + 一条单测。
依赖只有 `spring-boot-starter-web`、`agentscope-harness`、`agentscope-extensions-model-dashscope`（均为 2.0.5）。

运行与 curl 见 [`samples/minimal-agent/README.md`](../samples/minimal-agent/README.md)。

## 四、什么时候升级到下一档

- **要工具调用前问人 / 按租户或角色分权限**：再上 `permission-gate-落地.md` 这套
  （框架 `PermissionGate` 的 `pendingAsk/resume` 负责 ASK 状态，本仓库额外做的是：条件规则 + 把确认事件接到 HTTP/前端）。
- **要多产品 / 多租户 / 额度 / 审计 / 后台**：那才是本仓库主体的能力，按 `docs/packaging-落地.md` 的四层搬，别按模块逐个抄。
- **要陪聊类危机识别 / 人设一致性**：看 `compaction-落地.md`、`memory-longterm-落地.md` 那套危机闸中间件，绑定业务语义，按需裁剪。

## 五、实测：框架默认（A）不是「只有 echo 一个工具」

无 `disable*` 启动后，Builder 默认注册的工具还有：文件读写/检索（`list_files` `read_file` `grep_files`
`glob_files` `write_file` `edit_file`）、`execute`（shell）、`web_fetch` / `web_search`、
`memory_*` / `session_*`、`agent_spawn` / `agent_list` / `agent_send`、`task_*`、`load_skill_through_path`。
也就是说 A 档的「默认」包含 **shell 执行、文件读写与联网**——这也是本仓库在 `HarnessAgentFactory`
里先 `disableShellTool()` 等的原因之一。演示可用；生产要按需 `disableShellTool()` / `disableWebTools()` /
`disableFilesystemTools()` 收紧。

实测启动：Spring Boot 3.5.5 / Tomcat 10.1.44 / 8080，2.2 秒起来；工作区 `.agentscope/workspace`
不存在时只打 WARN 不阻塞。没有 `DASHSCOPE_API_KEY` 时在 `HarnessAgent.builder().model(...)` 就失败（启动期）。

## 六、流式契约（来自教程 04）

同一条 SSE 流里：`text_block_delta` 是**追加**（片段接前面），`agent_result` 是**结束态全文**（整段替换）。
把 `agent_result` 当增量追加会让回答末尾重复一整段。示例里的 `SseFrames` 就是这两条的映射，
详见 [`tutorial/04-sse-stream-lifecycle/index.md`](tutorial/04-sse-stream-lifecycle/index.md)。

## 明确不做

- 示例不做鉴权、租户、额度、并发闸、审计、数据生命周期、会话持久化、`seq`、心跳、断线重连
- 不加入主仓库 reactor，不参与主 CI 的全量构建
- 不把「用框架默认」伪装成生产方案：生产仍需自己补权限、限流与审计

## 验证

```powershell
mvn -f samples/minimal-agent/pom.xml test        # 编译 + SseFramesTest（不调模型）
```

真实模型调用需要环境变量 `DASHSCOPE_API_KEY`，按 README 的 curl 手工验证一次。
