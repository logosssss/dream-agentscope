# Nacos MCP 管理自动发现接入 companion 落地

状态：**已完成**（2026-12-19）

> 背景：此前要在 companion 用 MCP，必须在 `agent-bootstrap.yaml` 的 `agentscope.runtime.mcp.servers` 手写 transport/url/headers。本次让 **Nacos MCP 管理里发布好的远程 MCP，只需加进允许清单，下一轮创建 Agent 自动可用**；只给 companion（智能搭子）接，RAG 仍不挂 MCP；原有手写 `mcp.servers` 完整保留且同名 key 优先。

## 一、已确认的决策

| 项 | 结论 |
|---|---|
| 验收口径 | Nacos MCP 管理（`dream-agentScope`）是 MCP 定义/端点来源；业务配置只维护允许清单 `agentscope.runtime.mcp.nacos.enabled / names / cache-ttl-seconds`，不再写 transport/url/headers。发布 + 加名字后热生效，无需重启和环境改动 |
| 接入范围 | **仅 companion（智能搭子）**；RAG 不挂 MCP，工具面仍只有 `knowledge_search`；echo / docs 不挂 |
| Nacos 连接 | 复用用户进程现有 `agentscope.nacos.*`；不新增账号/密钥 |
| 允许清单 | `agentscope.runtime.mcp.nacos.names` 写 **Nacos MCP Server 准确名称**（可含点/斜杠，如 `ai.sidetrip.connect/weather`）；不自动发现所有 MCP，避免误加载未审核服务和工具膨胀 |
| 版本与刷新 | 读 Nacos `latest` 已发布版本（`McpService.getMcpServer(name)`）；60 秒 TTL 懒刷新（下一轮创建 Agent 时），发布新版本/回滚后等待 TTL 生效，无需重启 |
| 支持类型 | 一期只自动接 **远程 MCP**：Nacos 定义里解析到的 streamable HTTP 映射 `transport=http`，SSE 映射 `transport=sse`；本地 stdio、npm/docker 包型 MCP **不自动启动**（仍可走手写 `mcp.servers`）。没有可用远程端点/disabled/非 active 的定义跳过并 WARN |
| 端点映射 | 优先 `McpServerDetailInfo.frontendEndpoints`（Nacos 解析好的前端端点）；其次 `backendEndpoints`；最后 `remoteServerConfig.frontEndpointConfigList`。URL 由协议 + host + 非默认端口 + path 组成；headers 从端点/远程配置读取；**URL 与 headers 里的 `${ENV}` 都按现有 `McpToolsConfigFactory` 规则展开（缺省按空串）**，所以 Nacos 定义里只存占位符、Key 留在运行环境 |
| 失败/下线 | 同 Nacos Skill：暂时失败保留上次成功配置（没有缓存就跳过），对话照常并与 TTL 退避；Nacos 明确 NOT_FOUND/下线/无可用远程端点，或从允许清单移除：下一轮立即移除；日志只带 MCP 名与异常类，按 TTL 限频 |
| 手写配置与优先级 | 现有 `agentscope.runtime.mcp.servers`（github stdio 等）保持不变；先合并手写 servers，再加入 Nacos 来源中未撞 key 的项，**同名 server key 手写优先**；两个 Nacos 名称清洗后撞 key 时后一个加名称哈希，不覆盖已有项 |
| Nacos 工具名 | 自动发现的 MCP `prefixToolNames=true`（运行时 server key 来自 Nacos 名清洗，如 `ai.sidetrip.connect/weather` → `ai_sidetrip_connect_weather`，工具名形如 `ai_sidetrip_connect_weather__current_weather`），避免和内置工具/手写 MCP 重名；`required=false` 软失败 |
| 首批验证 | 用已导入 Nacos 的 `ai.sidetrip.connect/weather`（1.0.0）验证：从业务配置移除手写 `sidetrip-weather`，允许清单加 `ai.sidetrip.connect/weather`，重启后问深圳天气仍可用，且工具名带 Nacos 来源前缀 |

> 与 Skill 不同：MCP **不追加**额外系统提示词；工具通过 Harness 的工具注册与 schema 让模型发现。现有权限闸/工具策略沿用，不做 MCP 专用内容扫描；外部 MCP 工具描述按第三方不可信内容看待，只把受信 MCP 加入允许清单。

## 二、实现位置

- `agent-core/agent-runtime/src/main/java/com/zhu/runtime/config/AgentRuntimeProperties.java`
  - `Mcp` 增加 `nacos`（`enabled` 默认 false、`names` 默认空、`cache-ttl-seconds` 默认 60）；`validate()` 校验 TTL >= 1、允许清单名字非空白/不含空白/≤512（MCP 名允许点/斜杠，和 Skill 名规则不同）。
- `agent-app/agent-bootstrap/src/main/resources/nacos-allowlist.yml`
  - 业务 `prefixes` 增加 `agentscope.runtime.mcp.nacos`。
- `agent-core/agent-runtime/src/main/java/com/zhu/runtime/infrastructure/agent/`
  - `NacosMcpLoader`：读取 Nacos MCP 的缝。
  - `CachedNacosMcpServers`：允许清单 + 60 秒 TTL 懒刷新 + 失败保旧/缺失移除缓存。
  - `NacosMcpServerMapper`：Nacos `McpServerDetailInfo` → Harness `McpServerConfig`（远程 http/sse、端点优先级、headers、`${ENV}` 展开、stdio 跳过、软失败与工具前缀）。
  - `NacosMcpRepositoryProvider implements DisposableBean`：复用 `agentscope.nacos.*` 建 `AiService`，`ai.mcp().getMcpServer(name)`；`mergeInto(ToolsConfig manual)` 合并手写与 Nacos 配置；退出时 shutdown 客户端。
- `agent-products/agent-product-companion/.../CompanionResidentAgentBinding.java`
  - 可选 setter 注入 `NacosMcpRepositoryProvider`；`customize` 里 `mcpTools = nacosMcp.mergeInto(mcpTools)`，有任一 server 才 `builder.toolsConfig(...)` 并挂现有 `mcpServerRegistrationListener`。**RAG / echo / docs 不接**。

## 三、当前 Nacos 业务配置（已迁移）

`dream-agentScope` 的 `agent-bootstrap.yaml`（手写 `sidetrip-weather` 已移除）：

```yaml
agentscope:
  runtime:
    mcp:
      nacos:
        enabled: true
        names:
          - ai.sidetrip.connect/weather
        cache-ttl-seconds: 60
      servers:
        github:
          ... # 原手写 GitHub stdio 保持不变
```

- 代码默认 `enabled: false`、`names: []`；不启用时完全不查 Nacos MCP、不改变现有手写 servers。
- 加新 MCP：在 Nacos MCP 管理导入/发布为 online（Nacos 名称必须与允许清单一致），把名字加入 `names`，等约 60 秒或重启本地进程；Nacos 侧新版本/下线同样按 TTL 刷新。
- 允许清单写的是 Nacos MCP 管理里的资源名（`ai.sidetrip.connect/weather`），**不是**之前手写时自取的 `sidetrip-weather`。

### 百炼图像生成 MCP（`bailian-image`，已按方式二接入）

Nacos MCP 管理 `dream-agentScope` 中已创建并发布：

| 项 | 值 |
|---|---|
| Nacos MCP 名 | `bailian-image`（版本 `1.0.0`） |
| 协议 | `mcp-streamable`（客户端 transport=http） |
| 远程端点 | `https://dashscope.aliyuncs.com:443` + path `/api/v1/mcps/TextGenerateImage/mcp`；以 Nacos `remoteServerConfig.frontEndpointConfigList` 形式保存（type `streamable-http`、protocol `https`、endpointType `BACKEND`、endpointData `dashscope.aliyuncs.com:443`） |
| 鉴权 Header | `Authorization: Bearer ${DASHSCOPE_API_KEY}`（Nacos 里只存占位符，Key 留在运行环境；`NacosMcpServerMapper` 在映射时用 `McpToolsConfigFactory.resolve` 展开 URL/headers） |
| 允许清单 | 业务配置 `agentscope.runtime.mcp.nacos.names` 已加入 `bailian-image`（保留 weather、amap） |

说明：该资源由 Nacos 客户端 `releaseMcpServer` 创建时 `frontEndpoints/backendEndpoints` 为空、`remoteServerConfig.frontEndpointConfigList` 有 1 项；`NacosMcpServerMapper` 的第三级 fallback 正好使用该列表。真实冒烟（临时测试已删）验证：映射得到 `transport=http`、URL 正确、`Authorization` 已从 `${DASHSCOPE_API_KEY}` 展开为实际 Bearer 值（测试只打印 header 名与 resolved 布尔，不打印 Key），构建 HarnessAgent 后注册出 3 个工具：

`bailian-image__bailian_image_gen`、`bailian-image__bailian_image_edit`、`bailian-image__bailian_image_fusion`。

本地运行时需要在 `.env`（或启动环境）里有 `DASHSCOPE_API_KEY`；修改了 env 展开代码后需重启本地 `BootstrapApplication`。

### Nacos 工具列表 `toolSpec` 回填（2026-12-19）

Nacos 页面的「工具列表」读取的是 MCP 定义里的静态 `toolSpec`，Nacos 不会主动连接远端 MCP 探测；之前三个 MCP 的 `toolSpec` 均为空，所以页面显示「暂无工具」，但运行时仍然正常（客户端连上后自己 `tools/list`）。已做一次性回填：

1. 用 `McpClientBuilder`（streamable HTTP/SSE + 现有映射出的 URL/headers，含 `${ENV}` 展开）连接每个 MCP，调用 `initialize()` + `listTools()` 取回 `McpSchema.Tool` 的 `name / description / inputSchema`；
2. 转成 Nacos `McpToolSpecification.tools`，带上当前版本复制出的 `remoteServerConfig` 发起新版本 `releaseMcpServer`；
3. 新版本初始为 online 但 `latest=false`，再调用 Nacos Admin API `POST /nacos/v3/admin/ai/mcp/online`（`namespaceId`、`mcpName`、`version`）把 latest 指向带 `toolSpec` 的新版本。

回填结果（已查 Nacos 最新详情确认）：

| Nacos MCP | latest 版本 | `toolSpec.tools` |
|---|---|---|
| `bailian-image` | `1.0.1` | 3：`bailian_image_gen`、`bailian_image_edit`、`bailian_image_fusion` |
| `amap-mcp-server` | `1.0.4` | 15：`maps_direction_*`、`maps_geo`、`maps_text_search`、`maps_weather` 等 |
| `ai.sidetrip.connect/weather` | `1.0.1` | 5：`geocode_place`、`current_weather`、`daily_forecast`、`hourly_forecast`、`air_quality` |

说明：`toolSpec` 只是 Nacos 侧的静态元数据快照，适合展示/治理；实际 Agent 工具仍由运行时连 MCP 后 `tools/list` 实时决定。以后远端 MCP 工具变更时如需 Nacos 页面同步，可按上述方式再回填一个版本。回填用的临时测试已删除，不进 CI。

回填时还修复了一个细节：`amap-mcp-server` 1.0.3 复制了旧的 `serviceRef` 但新版本下没有后端端点实例（`backendEndpoints=0`、`frontEndpointConfigList=null`），运行时映射会找不到地址；已从 1.0.2 的后端端点复制出 `frontEndpointConfigList`（含 `/mcp?key=...`）并以 `1.0.4` 重新发布为 latest。最终三个 MCP 的 latest 都是 `remoteCfg=1`、`toolSpec` 非空（bailian 3 / amap 15 / weather 5），运行时 fallback 映射可用。

## 四、验证

- 单元测试：
  - `CachedNacosMcpServersTest`（5 个）：TTL 内只拉一次、TTL 后刷新、禁用/空清单/移出清单立即移除、暂时失败保留旧值且 TTL 退避、首次失败为空可恢复、明确缺失移除。
  - `NacosMcpServerMapperTest`（5 个）：frontendEndpoints → http / sse、非默认端口、fallback 到 remoteServerConfig 并带 headers（含 `${ENV}` 展开）、stdio 跳过、disabled/non-active 跳过。
  - `AgentRuntimePropertiesTest` 新增 Nacos MCP 默认值/名称与 TTL 校验；`NacosStartupConfigSupportTest` 新增 `agentscope.runtime.mcp.nacos` 白名单；`NacosSkillWiringTest` 新增 companion 使用 NacosMcp/KAG 等不接的源码约定。
- 真实 Nacos 冒烟（临时测试已删除，不进 CI）：`NacosMcpRepositoryProvider.mergeInto(null)` 成功从 Nacos 读到 `ai.sidetrip.connect/weather`，映射 key `ai_sidetrip_connect_weather`、`transport=http`、`url=https://demo-weather.sidetrip.ai/mcp`、`prefixToolNames=true`；用该配置构建 HarnessAgent 后工具列表出现 `ai_sidetrip_connect_weather__current_weather / hourly_forecast / daily_forecast / air_quality / geocode_place`。

## 五、本地验证步骤（重启后）

1. 重启本地 `BootstrapApplication`（加载本次新代码；Nacos 业务配置已迁移为 `mcp.nacos` 允许清单且移除手写 weather）。
2. `/companion` 问「用天气工具查一下深圳现在的天气」。
3. 预期日志出现 `ai_sidetrip_connect_weather__geocode_place`、`ai_sidetrip_connect_weather__current_weather` 等工具调用，回答有深圳天气；不再依赖 `sidetrip-weather` 手写 URL。
4. Nacos 控制台 MCP 管理修改/重新发布该 MCP 版本后等约 60 秒再问，应使用新定义；从 `names` 移除该名称后下一轮应不再有该工具（未到 TTL 时本次进程重建/重建逻辑仍以实际下拉为准）。

## 六、明确不做 / 后续

- 不做 Nacos MCP 全量自动发现（必须允许清单）；不做本地 stdio/npm/docker 包型自动启动；不做按 Agent 拆分清单（一期仅 companion）。
- 不做 Nacos `subscribeMcpServer` 实时订阅/后台刷新（TTL 懒刷新）；不做 MCP 写回/自动发布；不启 MCP 专用审批/扫描。
- 不改变 RAG 工具边界、不改变既有手写 GitHub MCP 配置；不在 Nacos 明文放密钥（headers 支持 `${ENV}` 占位）。

## 七、参考

- `docs/mcp-落地.md`（原 MCP 清单/本地可执行检查说明）
- [Nacos MCP 管理](https://nacos.io/docs/latest/manual/user/ai/mcp-registry/)
- [Nacos AI 资源导入插件](https://nacos.io/docs/latest/plugin/ai-resource-import-plugin/)
