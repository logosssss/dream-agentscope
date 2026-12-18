# minimal-agent

用 **AgentScope Harness** 跑一个 Agent 的最小示例：一个 Agent、一个工具、一条 SSE 流。
不连 MySQL / Redis / Milvus / Nacos，也不带租户、额度、审计、权限、中间件。
这是 `docs/reuse-minimal-agent.md` 里「D（只借鉴）+ A（用框架默认能力）」的实际代码。

## 前提

- JDK 21、Maven 3.9+
- 环境变量 `DASHSCOPE_API_KEY`（模型 `dashscope:qwen-plus` 由 `agentscope-extensions-model-dashscope` 的 SPI 注册，密钥从该变量读取）
- **没有凭证时启动就会失败**（`HarnessAgent.builder().model(...)` 在 build 时创建模型），报错为
  `Environment variable DASHSCOPE_API_KEY is required to auto-create model: dashscope:qwen-plus`

## 运行

```powershell
$env:DASHSCOPE_API_KEY = "sk-..."      # 你自己的 key，不要提交进仓库
mvn -f samples/minimal-agent/pom.xml spring-boot:run
```

另开一个终端（Windows PowerShell 用 `curl.exe`）：

```powershell
curl.exe -N -X POST http://localhost:8080/api/chat/stream `
  -H "Content-Type: application/json" `
  -d '{"text":"用 echo 工具回显：你好"}'
```

期望看到 `event:text_block_delta` 的多帧（追加），以及最后一条 `event:agent_result`（整段替换）。
具体帧数取决于模型和工具调用，至少会有 `agent_result`。

跑单测（不启动 Spring、不调模型）：

```powershell
mvn -f samples/minimal-agent/pom.xml test
```

## 文件

| 文件 | 作用 |
| --- | --- |
| `MinimalApplication.java` | `@SpringBootApplication` 入口 |
| `AgentConfig.java` | `HarnessAgent.builder()`：只填 `name / agentId / sysPrompt / model / toolkit`，其余用框架默认 |
| `DemoTool.java` | `@Tool` + `@ToolParam` 的 `echo` 工具，`toolkit.registerTool` 注册一次 |
| `SseFrames.java` | 框架事件 → `text_block_delta` / `agent_result` 两帧的纯映射 |
| `SseController.java` | `POST /api/chat/stream`，返回 `Flux<ServerSentEvent>`（Spring MVC，不需要 WebFlux） |
| `SseFramesTest.java` | 单测：两种事件的类型与文本、未知事件不推 |

## 实测：A 档默认打开了什么

零 `disable*` 启动后，框架默认注册的工具不止 `echo`——日志里还能看到 `list_files / read_file /
grep_files / glob_files / write_file / edit_file / execute / web_fetch / web_search / load_skill_through_path`、
`memory_search / memory_get / memory_save`、`session_*`、`agent_spawn / agent_list / agent_send`、`task_*`。
也就是说**默认含 shell 执行、文件读写和联网抓取**，演示够用，生产请按需加 `disableShellTool()`、
`disableWebTools()`、`disableFilesystemTools()` 等关掉不用的。

另外它会读工作区 `<当前目录>/.agentscope/workspace`（不存在只打一行 WARN，不阻塞启动；可在 `Builder.workspace(...)` 指定）。
根 `.gitignore` 已忽略 `.agentscope/` 和 `target/`。

## 明确不做

- 没有鉴权、租户、额度、并发闸、审计、数据生命周期
- 不挂本仓库那 8 个中间件（危机/人设/审批/写文件限额…），不接 `ProductModule`
- 不做 `seq`、心跳、断线重连
- 没有会话存储（多轮上下文靠 Harness 默认）
- 不是生产模板：生产请回到本仓库的模块分层与 `docs/*-落地.md`

更多说明与「什么时候该升级到权限/平台」见 [docs/reuse-minimal-agent.md](../../docs/reuse-minimal-agent.md)。
