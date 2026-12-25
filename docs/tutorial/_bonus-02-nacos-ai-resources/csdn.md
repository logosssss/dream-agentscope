<!-- CSDN 排版：行内标识改为纯文本，避免 CSDN 默认 code 下划线；图片为 jsDelivr 外链，需先把本目录推送到 GitHub。若发布前外链不可用，可在 CSDN 编辑器上传 assets 下 4 张 fig-*.png 替换。 -->

> **CSDN 版说明。** 本文是《AgentScope 落地实战》加餐 02 的 CSDN 专用排版：保留公众号版全部小节与事实，并按 CSDN 阅读习惯改为短段、子标题、列表与结论框；另加「CSDN 补充一～四」四节，包含缓存/映射代码走读、toolSpec 回填与版本操作、百炼模型 provider 分层、验证矩阵与部署边界。

> **《AgentScope 落地实战》加餐 02。** 代码基线 main（提交 32b67c3，2026-12-19 已部署现网），仓库：<https://github.com/logosssss/dream-agentscope>
>
> 正式系列目录见 [series-plan.md](https://github.com/logosssss/dream-agentscope/blob/main/docs/tutorial/series-plan.md)。加餐篇不占 01–14 正式序号；发布前打 tag lesson-bonus-02。

## 配置完成不等于运行时可用

Nacos 3.3 把 Prompt、Skill、MCP 放进了同一套 AI 资源管理界面。控制台里能看到版本号、发布按钮和工具列表，发布后也没有要求重启应用。表面上看，动态 AI 资源的接入只剩“在 Nacos 里点保存”这一步。

真正把三条链路接到 Dream-SaaS 的 companion 之后，排障现场出现的却是另一组现象：

- Nacos 里 MCP 的「工具列表」全是「暂无工具」；
- 高德 MCP 先报 **INVALID_USER_KEY**，改完参数名后日志变成 **Invalid SSE response. Status code: 405**；
- 从 Registry 导入的 uvx 包型图像 MCP 永远不会被自动拉起；
- 对话模型以版权理由拒绝生成图片，而同一套图像工具在另一轮对话里又能正常出图；
- Prompt 管理里发布新版本后，变量列表被清空，运行时直接回退代码兜底。

这些现象共同指向一条边界：**Nacos 是控制面，不是数据面**。它保存定义、版本和发布状态；真正决定这一轮对话能不能用、用的是哪一版、失败后怎么办的，是用户进程在创建 Agent 时的动作。

控制面与数据面之间的这段连接，需要允许清单、版本选择、缓存、降级、映射和显式缺失判定共同定义。缺少任何一项，配置热更新都会表现成“偶发不生效”或“改了以后更难查”。

> **本文要点**
>
> - 三条链路的生效时点与失败策略各不相同：Prompt 订阅 latest，Skill 与 MCP 是 60 秒 TTL 懒刷新。
> - Nacos 的 PUBLIC 可见范围不等于运行时授权；能否加载由应用自己的允许清单决定。
> - MCP 自动发现只接远程 HTTP/SSE，stdio 包型不自动启动；端点映射、${ENV} 展开、工具前缀与失败语义都在运行时完成。
> - 控制台工具列表读的是静态 toolSpec，运行时工具由客户端 tools/list 决定；回填后必须核对 latest 与端点。
> - 六个真实故障分别落在控制面元数据、鉴权、可选 SSE 流、stdio 类型、模型策略、Prompt 变量六个不同层级。

本文按现象、机制、改法拆开三条链路，重点放在 MCP，并把 Prompt 与 Skill 作为同一套治理规则的对照组。所有类名、配置键、版本号与报错原文均来自仓库代码与 2026-12-19 的现网记录，不包含任何密钥值。

## 一、三条链路的全景：同一控制面，三种数据面落点

三条链路共用用户进程已有的 agentscope.nacos.\* 连接：server-addr、namespace、username、password 来自环境变量 NACOS_ADDR、NACOS_NAMESPACE、NACOS_USERNAME、NACOS_PASSWORD。

业务配置在 dream-agentScope 的 agent-bootstrap.yaml（Group AGENT_PLATFORM），只有白名单前缀会被热更新接收：agentscope.runtime.skills、agentscope.runtime.mcp.nacos 等。Nacos 控制台是 Prompt 的唯一编辑源；仓库里的 skills/ 只是上传源稿，运行时不回写。

### 三条链路对照

| 资源 | Nacos 配置 | 读取方式 | 生效时点 | 挂载对象 | 失败策略 |
|---|---|---|---|---|---|
| Prompt | 4 条 Prompt Key，固定读 latest | NacosPromptCache 启动预订阅，收到事件替换缓存 | 下一次请求（每次构建/调用读取） | companion、RAG、文档问答、评测裁判 | 空/非法/失败回退代码兜底 |
| Skill | agentscope.runtime.skills.nacos.enabled/names/cache-ttl-seconds | 只读 AgentSkillRepository，按名读 latest，60 秒 TTL 懒刷新 | TTL 到期后的下一次 Agent 构建 | companion 与 RAG；echo/docs 不挂 | 暂时失败保留旧值；明确缺失移除；无缓存跳过 |
| MCP | agentscope.runtime.mcp.nacos.enabled/names/cache-ttl-seconds | McpService.getMcpServer(name) 取最新在线版本，60 秒 TTL 懒刷新 | TTL 到期后的下一次 Agent 构建 | 仅 companion；RAG/echo/docs 不挂 | 暂时失败保留旧值；明确缺失/无远程端点移除；required=false 软失败 |

### 订阅推送与 TTL 懒刷新

Prompt 走的是**订阅推送**：AiService 提供 subscribePrompt(key, null, null, listener)，变更事件可即时更新内存缓存。

Skill 与 MCP 走的是**按次构建 + TTL 懒刷新**：不新开后台线程，不订阅 subscribeSkill / subscribeMcpServer。原因在于用户进程按请求重建 Agent，工具和仓库都在 HarnessAgent.Builder 上挂载；在每次构建时读缓存已经足够，且不需要维护后台轮询的生命周期。

### 三条链路都不做全量自动发现

- Prompt 只管理代码里登记的 4 个键；
- Skill 只取允许清单 names 里的名字；
- MCP 同样只取允许清单；
- Nacos 里的可见范围 PUBLIC 只决定“谁读得到定义”，不决定“运行时是否加载”；
- 允许清单缺省为空、开关缺省关闭；不配置时完全不访问对应资源。

发布权归管理员，加载权仍归应用配置。这是三条链路最重要的共同边界。

![三条 Nacos 链路：控制面与运行时数据面](https://cdn.jsdelivr.net/gh/logosssss/dream-agentscope@main/docs/tutorial/_bonus-02-nacos-ai-resources/assets/fig-01-three-paths.png)

*三条 Nacos 链路：控制面与运行时数据面*

## 二、Prompt：订阅 latest，再用渲染校验兜住坏模板

Prompt 的实现核心是 **NacosPromptCache + PromptAppService + PromptTemplates**。

### 缓存与订阅规则

- 启动时对 4 条受管键调用 subscribePrompt(key, null, null, listener) 预订阅 latest，并读取初始值缓存为 Prompt(template, version)；
- 收到变更事件即替换；事件为 null 或空白模板时移除缓存；
- 订阅失败不缓存失败，下一次 load 重试；
- 未命中但已订阅的键保持订阅，之后在控制台创建并发布同样能热生效。

这里没有使用 Agentscope 自带的 NacosPromptListener：其首次未命中会缓存空哨兵且不暴露版本，首次创建后可能不生效。自研缓存把“读不到”和“读到空模板”分开处理：读不到走订阅重试，空模板走移除缓存，两者都不让坏值进入系统提示词。

### 渲染与兜底

渲染在 PromptAppService 完成。Nacos 变量列表里的默认值先作为基底，调用方传入的变量覆盖默认值；当前 4 个业务调用方都传空变量，因此模板实际取的是变量默认值。

渲染后仍残留任何双大括号（没有默认值的变量、未闭合占位符）都判为不合法，模板为空或来源抛错同样回退代码兜底。fallback 本身为空会直接拒绝，避免空提示词进入模型。

### 四条受管 Prompt 的读取点

| Prompt Key | 用途 | 读取点 | 代码兜底 |
|---|---|---|---|
| prompt.companion.system | 智能搭子 | CompanionResidentAgentBinding.systemPrompt()、AccessCaller.systemPrompt() | PlatformPrompt.SYSTEM_FALLBACK |
| prompt.rag.system | 知识库问答 rag-v1 | RagProductModule.systemPrompt() | RagPrompt.SYSTEM |
| prompt.docs.system | 文档问答 | AskService.complete()、DocsProductModule.customize() | DocsAskPrompt.SYSTEM |
| prompt.eval.judge.system | RAG 评测裁判 | DashScopeLlmJudgeClient.judge() | DashScopeLlmJudgeClient.SYSTEM |

### 管理端状态页只读，不替运行时背锅

管理端只读页 GET /api/admin/prompts/status 由管理进程直读 Nacos，展示状态 OK / NOT_CONFIGURED / NOT_FOUND / BLANK / PLACEHOLDER / FETCH_FAILED，不返回模板正文与服务端错误详情，也不冒充用户进程内存状态。

状态页与运行时缓存是两条独立读路径：状态页显示 OK，只能说明 Nacos 当前 latest 合法；用户进程是否已收到订阅事件，要以实际改一版后的对话或评测结果确认。

### 一个必须单独记录的变量坑

Nacos 3.3 的 POST /nacos/v3/admin/ai/prompt 发布新版本时不会保留 Prompt 变量列表。prompt.companion.system 原来的 4 个变量默认值都是空串，原模板里的双大括号变量在实际运行时会被渲染成空。

用 Admin API 追加菜谱规则并发布后，变量列表变成空，若模板仍保留双大括号占位符，PromptTemplates 会判定残留占位符并回退代码兜底。最终把占位符改成 <query> / <doc_id> / <user_input> / <summary> 静态写法，发布 1.0.2，模板不再含双大括号，运行时才稳定使用新 Prompt。

> **结论**
>
> 只要模板依赖变量默认值，就必须走保留变量定义的发布链路；用 API 发布后要回读 variables 与渲染结果，不能只看版本号变化。

## 三、Skill：只读仓库、60 秒 TTL 与工作区优先级

### 配置与挂载范围

Skill 的配置在 agentscope.runtime.skills.nacos：

- 默认 enabled=false、names=[]、cache-ttl-seconds=60；
- 校验要求名字匹配小写字母/数字/连字符规则且不超过 64 字符，TTL 不小于 1；
- NacosSkillRepositoryProvider 在配置启用、允许清单非空且 Nacos 客户端可用时，向 HarnessAgent.Builder 挂载 CachedNacosSkillRepository；
- companion 与 rag 通过可选 setter 注入；echo 与 docs 不挂，HarnessAgentFactory.configureCommon 也不挂。

### 缓存与只读边界

CachedNacosSkillRepository 实现 AgentSkillRepository，只读：save / delete 直接返回 false。

- 内部缓存每个 Skill，按 TTL 懒刷新；
- 暂时失败保留上次成功内容；没有缓存则跳过；失败后的下一次重试同样等到下个 TTL，不会每轮请求都打 Nacos；
- Nacos 明确 NOT_FOUND、已下线或从允许清单移除时，下一轮立即移除，不继续提供旧内容；
- 日志只带 Skill 名与异常类，按 TTL 限频。

### 下载、框架缓存与工作区优先级

底层下载复用 io.agentscope.core.nacos.skill.NacosSkillRepository，自动适配 Nacos 导出 ZIP 的 YAML frontmatter；dream-saas-guide 包含 SKILL.md 与 references/api-quickstart.md。

框架的 MarketplaceStager 会把参考资源渐进式缓存到工作区 .skills-cache/<scope>/.../，不写入用户 skills/，也不把 Skill 变成用户可编辑文件。disableDynamicSkills() 冻结的是构建期快照；每次请求重建 Agent 时仍会从外部仓库取最新快照。

外部 Skill 的工作区同名优先于 Nacos 仓库，框架原有优先级不变。

### 写面保持不变

只读外部仓库改变了工具列表，却没有改变写面：SkillManage、Curator、Promotion、Marketplace 写面保持关闭，不自动同步仓库源稿，不开启 Nacos Pipeline 安全扫描，不新增 Skill 专属危机闸。

### 真实模型冒烟里的提示词竞争

prompt.companion.system 里有强规则“平台设计文档、架构说明问题必须先调 docs_search，无结果回答未找到相关文档”，模型因此只调用 docs_search，不加载 Skill。

改法不是删除既有规则，而是在外部 Skill 仓库 active() 时于系统提示词末尾追加通用 SKILL_USAGE_HINT：

- 问题匹配 <available_skills> 中技能时，先调用 load_skill_through_path 加载 SKILL.md；
- 再用 docs_search 补充设计与架构文档；
- 规则不绑定具体 Skill 名称，后续新增允许清单里的技能同样适用。

## 四、MCP（上）：从手写 servers 到允许清单远程发现

### 两套配置并存

MCP 的第一版形态是 agentscope.runtime.mcp.servers 手写清单：每项写 transport、command/args/env 或 url/headers，由 McpToolsConfigFactory 转成 ToolsConfig 的 mcpServers。

这套手写配置目前仍完整保留：GitHub stdio 只读 MCP 就在其中，且支持 ${ENV} 占位、可选 stdio 可执行文件检查与 required 硬/软失败。

### Nacos 自动发现的 4 个类

- **NacosMcpLoader**：读取 Nacos MCP 的缝；
- **CachedNacosMcpServers**：允许清单、60 秒 TTL、失败保旧/明确缺失移除；
- **NacosMcpServerMapper**：把 Nacos McpServerDetailInfo 映射成 Harness McpServerConfig；
- **NacosMcpRepositoryProvider**：创建 AiService、合并手写配置、退出时关闭客户端。

配置在 agentscope.runtime.mcp.nacos：enabled 默认 false，names 是 Nacos MCP 管理里的准确名称，cache-ttl-seconds 默认 60。名字校验允许点与斜杠（如 ai.sidetrip.connect/weather），不允许空白，与 Skill 名规则不同。

### mergeInto 的合并顺序

NacosMcpRepositoryProvider.mergeInto(ToolsConfig manual) 的规则如下：

1. 先把手写 servers 放进有序 Map；
2. 再逐项加入 Nacos 来源；
3. 手写 server key 已存在时跳过 Nacos 项，显式配置优先；
4. 两个 Nacos 名称清洗后撞 key 时，后一个追加名称短哈希，不覆盖已有项；
5. 没有任何 server 时返回原值（可为 null）；
6. 只有合并结果非空才调用 builder.toolsConfig(...) 并挂现有 mcpServerRegistrationListener，避免空 map 覆盖工作区默认工具过滤。

### 只映射远程 MCP

NacosMcpServerMapper 只映射远程 MCP。传输类型由 Nacos 的 frontProtocol / protocol 与端点 type 判断：

- 包含 sse → 映射 transport=sse；
- 包含 stream 或 http → 映射 transport=http；
- stdio、npm、docker 包型 → 一律跳过。

端点优先级是：

1. McpServerDetailInfo.frontendEndpoints（Nacos 解析好的前端端点）；
2. 为空时退回 backendEndpoints；
3. 仍为空时使用 remoteServerConfig.frontEndpointConfigList 原始配置。

### URL 与 ${ENV}

URL 由协议、host、非默认端口（https:443 / http:80 省略）与 path 组成；path 自带 query 时原样拼接。

headers 从端点或远程配置读取。URL 与 headers 中的 ${ENV} 都交给 McpToolsConfigFactory.resolve 展开，缺失变量按空串，因此 Nacos 定义里可以只写：

```text
Authorization: Bearer ${DASHSCOPE_API_KEY}
```

真实 Key 留在运行环境。映射后的 McpServerConfig 固定 required=false、prefixToolNames=true。

### 工具前缀与当前允许清单

工具前缀来自 Nacos 名清洗后的 server key：

- ai.sidetrip.connect/weather → ai_sidetrip_connect_weather；
- 工具名如 ai_sidetrip_connect_weather__current_weather；
- bailian-image 的 3 个工具：bailian-image__bailian_image_gen / bailian_image_edit / bailian_image_fusion；
- howtocook 的 5 个工具以 howtocook__mcp_howtocook_ 开头。

前缀避免与内置工具重名，也方便从日志直接判断工具来源。超过 40 字符的 server key 会截断并追加名称哈希。

当前业务配置允许清单包含 4 个 MCP：

```yaml
mcp:
  nacos:
    enabled: true
    names:
      - ai.sidetrip.connect/weather
      - amap-mcp-server
      - bailian-image
      - howtocook
    cache-ttl-seconds: 60
# 手写 servers（github stdio 等）保留，同名 server key 优先
```

## 五、MCP（下）：缓存、失败保旧与明确缺失移除

### getServers() 的决策顺序

CachedNacosMcpServers.getServers() 的决策顺序决定“配置发布了但运行时不生效”属于哪一类：

| 条件 | 结果 |
|---|---|
| enabled=false 或允许清单为空 | 清空缓存，返回空，不访问 Nacos |
| 名称从允许清单移除 | 下一轮直接从结果与缓存移除，不等 TTL |
| 缓存条目不存在或 now - checkedAt >= TTL | 调用 loader 刷新并记录 checkedAt |
| loader 返回配置 | 缓存新配置并参与合并 |
| loader 返回 empty（NOT_FOUND、已下线、disabled、非 active、无远程端点） | 覆盖缓存为 null，下一轮移除旧项 |
| loader 抛异常且存在上次成功配置 | 保留旧配置，同时把 checkedAt 更新为当前时间，下一个 TTL 再重试 |
| loader 抛异常且没有旧配置 | 跳过该 MCP，对话不受影响；下个 TTL 再试 |

![MCP 自动发现：缓存、降级与版本选择](https://cdn.jsdelivr.net/gh/logosssss/dream-agentscope@main/docs/tutorial/_bonus-02-nacos-ai-resources/assets/fig-02-mcp-cache-flow.png)

*MCP 自动发现：缓存、降级与版本选择*

### 两个容易写错的地方

**第一，暂时失败与明确不存在必须分开。**

- 网络超时、Nacos 异常、JSON 解析异常属于暂时失败，保留上次成功定义可以避免一次网络抖动让工具从对话里消失；
- NacosException.NOT_FOUND、disabled、非 active、没有可用远程端点属于明确不可用，继续供旧工具是向模型暴露已下线能力，必须移除。

**第二，失败也要退避。**

如果失败只保留旧值而不更新 checkedAt，Nacos 故障期间每一轮请求都会重新拉取、重新超时、重新刷日志。实现中失败与成功一样写成一次检查时间，重试节奏仍由 TTL 控制，日志只输出 MCP 名与异常类，不输出 URL、Key、响应体。

### 测试固定了哪些边界

getServers() 返回 Map.copyOf 的不可变视图，缓存锁内只做读取与替换，合并发生在锁外。

CachedNacosMcpServersTest 用 5 个用例固定边界：TTL 内只拉一次、TTL 后刷新；禁用/空清单/移出清单立即移除；暂时失败保旧且按 TTL 退避；首次失败为空可恢复；明确缺失移除。

NacosMcpServerMapperTest 另外固定：前端 http/sse、非默认端口、fallback 加 headers 与 ${ENV} 展开、stdio 跳过、disabled/非 active 跳过。

### 与 Skill 降级哲学的异同

MCP 与 Skill 的降级哲学一致，但落地形式不同：

- Skill 通过只读仓库返回技能清单与资源；
- MCP 通过映射成 McpServerConfig 后交给 Harness 的 McpServerRegistrar 连接并注册；
- MCP 的 required=false 保证单个 MCP 连接失败不阻断整轮对话；
- 两者的允许清单都只决定加载范围，不替代 Nacos 的发布权限与可见范围治理。

## 六、真实故障复盘：六个“看起来像配置问题”的现象

![排障决策树：先判层级，再看报错](https://cdn.jsdelivr.net/gh/logosssss/dream-agentscope@main/docs/tutorial/_bonus-02-nacos-ai-resources/assets/fig-03-troubleshooting.png)

*排障决策树：先判层级，再看报错*

### 1. Nacos 工具列表全是「暂无工具」

Nacos MCP 详情页的「工具列表」读取的是定义里的静态 toolSpec，不是 Nacos 主动连接远端 MCP 探测的结果。最初 4 个 MCP 的 toolSpec 都是 null：bailian-image 由 releaseMcpServer 创建时未带工具；weather/amap 从 Registry 导入也不带；howtocook 创建时直接带 schema。页面因此统一显示暂无工具。

运行时并不依赖它：客户端连上远端后自己发 tools/list，所以对话功能正常。

**回填步骤：**

1. 用 McpClientBuilder 按已映射的 URL/headers 建异步客户端，initialize() 后 listTools()；
2. 把每个 McpSchema.Tool 的 name、description、inputSchema 转成 Nacos McpTool；
3. 带上原 remoteServerConfig 发新版本；
4. 新版本由 releaseMcpServer 创建后仍是 online 且 latest=false；
5. 再调用 POST /nacos/v3/admin/ai/mcp/online（namespaceId、mcpName、version）把 latest 指过去。

force-publish 不接受已经是 online 的版本，反而会报 MCP force-publish does not accept Version status online。

**版本复制反例：**回填 amap 时，1.0.3 复制了旧 serviceRef，但新版本下 backendEndpoints=0 且 frontEndpointConfigList=null，运行时映射找不到地址。修复是从 1.0.2 拿回后端端点，写入新版本 frontEndpointConfigList，重新发布 1.0.4 并上线。

最终 latest 与 toolSpec 工具数：

| Nacos MCP | latest 版本 | toolSpec 工具数 |
|---|---|---|
| bailian-image | 1.0.1 | 3 |
| amap-mcp-server | 1.0.4 | 15 |
| ai.sidetrip.connect/weather | 1.0.1 | 5 |
| howtocook | 1.0.0 | 5 |

toolSpec 只是 Nacos 侧静态快照；远端工具变化后 Nacos 页面要同步，仍需再做一次回填。

### 2. INVALID_USER_KEY 与 405：鉴权失败和可选 SSE 流不是同一件事

高德 MCP 在 Nacos 里的 remoteServerConfig 使用 serviceRef，解析出后端端点为 https://mcp.amap.com:443/mcp，没有 headers。运行时映射出该 URL 后，高德返回 JSON：

```text
{"status":"0","info":"INVALID_USER_KEY","infocode":"10001"}
```

mcp-core 无法把它解析成 JSON-RPC/SSE 消息，日志出现 Cannot deserialize JSONRPCMessage。高德 MCP 要求 Streamable HTTP 地址带 key 查询参数；Nacos 定义里手工加参数时把 key 拼成了 kye，所以仍然无效。

改成 ?key=... 并发布新版本后，高德认了 Key，但连接日志出现新的报错：

```text
Invalid SSE response. Status code: 405
{"jsonrpc":"2.0","error":{"code":-32000,"message":"Method not allowed"},"id":"null"}
```

机制在 mcp-core 0.17.2 的 HttpClientStreamableHttpTransport：initialize 成功后会用 GET /mcp 尝试打开可选的服务端推送 SSE 流；高德 /mcp 只支持 POST，返回 405。ResponseSubscribers.SseLineSubscriber 在判断状态码之前按 SSE 行解析响应体，于是对 JSON 响应抛 McpTransportException，日志由 LifecycleInitializer 打成 WARN。

该告警不代表 MCP 初始化失败；同一进程随后的 Agent 构建仍注册出 amap-mcp-server__maps_weather、maps_geo、maps_text_search、maps_direction_driving 等 15 个工具，调用正常。判据是 MCP registered 与工具列表，而不是单看这条 WARN。

**安全提醒：**高德的 Key 直接放在 URL path 的 query 中，这是 Nacos 端点定义的一部分，也意味着有 Nacos 读权限的人能看到明文；测试后应轮换 Key，并控制 Nacos 命名空间读权限。

百炼图像 MCP 的鉴权则是 headers 中的 Authorization: Bearer ${DASHSCOPE_API_KEY}，由映射器的 ${ENV} 展开，不在 Nacos 中保存真实 Key。同样是“远程 MCP”，鉴权通道不同，映射与治理要分别覆盖 query 与 headers。

### 3. 百炼图像 MCP：远程 HTTP 能自动发现，uvx 包型不会

百炼图像生成 MCP 以 bailian-image v1.0.1 接入 Nacos，端点类型 streamable-http、endpointData=dashscope.aliyuncs.com:443、path /api/v1/mcps/TextGenerateImage/mcp，headers 里保存 Authorization: Bearer ${DASHSCOPE_API_KEY}。

Nacos getMcpServer 返回的 frontEndpoints/backendEndpoints 为空，remoteServerConfig.frontEndpointConfigList 有 1 项，映射器第三级 fallback 生效；运行时冒烟得到 transport=http、正确 URL 与展开后的 header，并注册 3 个工具。

同一页面上另有 io.github.AceDataCloud/mcp-qwen-image，协议为 stdio，客户端配置是 uvx mcp-qwen-image 2026.10.11.0 加环境变量 ACEDATACLOUD_API_TOKEN。这是 npm/PyPI 包型本地进程，不是远程端点。

一期自动发现明确规定只自动接远程 HTTP/SSE，NacosMcpServerMapper 对 stdio 定义返回 empty，因此把它加入 mcp.nacos.names 不会生效，只会在日志里出现跳过 WARN。要使用这类 MCP，当前只能手写 agentscope.runtime.mcp.servers 的 transport=stdio、command=uvx、args 与 env，并确保所在机器安装 Node/npm 或 uvx，或后续单独扩展 Nacos 来源的 stdio 支持并评估本地包安装、执行与安全成本。

### 4. 模型拒绝生成图片，不是应用的版权拦截

一次“生成《七龙珠》超级赛亚人四”的请求里，对话返回了整段版权说明并建议改成原创角色，MCP 图像工具没有被调用；换成另一轮对话或另一模型，同一套 bailian-image 工具成功出图，图片带「千问」水印。

应用代码没有版权关键词拦截规则，现有安全闸处理危机与人格边界；这段拒绝文本来自当前对话模型。dashscope: 原生接口只接受 Qwen 原生模型，把 glm-5.4 等第三方模型配置成 dashscope:glm-5.4 时，百炼返回 400 InvalidParameter: url error, please check url！；通过新增的 bailian: provider 走百炼 OpenAI 兼容模式后，bailian:glm-5.4、kimi-k3.1-pro、deepseek-v4.1-flash-*、qwen4-35b-a3b 均可正常返回。

不同厂商模型的内容策略不同，GLM/Kimi/DeepSeek 对版权/IP 角色更保守，Qwen 系的工具调用倾向更强。排障顺序是：

1. 先看日志 PRE_REASONING | model=... 确认当前文本模型；
2. 再换 Qwen 模型并新开会话复测；
3. 最后才检查工具；
4. 若换模型后仍拒绝，属于模型或平台安全策略，应用层不通过提示词绕过。

qwen-image-2.1-pro 是视觉/图片模型，不是聊天模型，不能填成聊天模型坐标；图片能力走 bailian-image MCP。

### 5. 菜谱 MCP：远程服务无鉴权时必须只绑回环

howtocook-mcp@0.2.2 是 Node 包，支持 stdio / SSE / Streamable HTTP；HTTP 模式用 --transport http --port 18080，端点为 /mcp，提供 5 个工具（全部菜谱、按 ID 查菜谱、按分类查菜谱、推荐餐食、今天吃什么），322 道菜谱。

它的默认 httpServer.listen(PORT) 监听所有网卡、CORS 为 *、没有鉴权。部署侧用 Node preload 劫持 net.Server.prototype.listen，在 listen(port, cb) 时补 127.0.0.1，不改 npm 包源码；现网 Linux 以 systemd 运行并加 IPAddressDeny=any + IPAddressAllow=localhost 双保险，监听 127.0.0.1:18080。

Nacos 里登记远程端点 http://127.0.0.1:18080/mcp，toolSpec 直接带上 5 个工具 schema；mcp.nacos.names 加入 howtocook 后仅 companion 使用。

业务配置是本地与现网共用的。Nacos 允许清单加了 howtocook 后，任何运行新代码的用户进程都会尝试连本机 127.0.0.1:18080；未部署该 sidecar 的机器只会软失败 WARN，不影响其他对话，但工具不可用。因此现网启用前必须先在对应主机部署常驻服务，本地 Windows 用 start-local.ps1，Linux 用 systemd 模板，不能只改 Nacos 清单。

### 6. 发布 Prompt 后变量消失，运行时回退兜底

这是三条链路里唯一由管理 API 语义带来的坑。Nacos 3.3 发布 Prompt 新版本的 POST /nacos/v3/admin/ai/prompt 在更新现有 Prompt 时把 variables 写空；如果模板仍包含双大括号占位符，PromptAppService 渲染后检测到残留，按设计回退代码兜底。

表现不是报错，而是“新 Prompt 不生效、对话行为像旧版”。回读 /nacos/v3/admin/ai/prompt/detail 可看到 variables 为空、模板仍含占位符。

修复有两种：

- 把模板中的占位符改为不带双大括号的静态文本；
- 或通过控制台草稿/发布流程保留变量定义后再发布。

发布后必须同时核对版本、模板、变量与运行时效果，不能把“latest 已变”当作唯一验收条件。

## 七、把 Nacos 从配置存储变成运行时治理：检查表

把三条链路收束，可复用的检查表如下：

| 检查项 | 要求 | 反例 |
|---|---|---|
| 编辑源单一 | 平台级 Prompt/Skill/MCP 定义以 Nacos 为唯一发布源，应用只读 | 仓库自动覆盖控制台定义 |
| 允许清单 | names 只列审核过的资源；默认关闭、空清单不访问 | 自动加载 PUBLIC 全量 MCP/Skill |
| 版本策略 | 固定读 latest；发布/回滚靠新版本 | 标签灰度与调用方锁版本混用 |
| 生效时点 | Prompt 下次调用；Skill/MCP 在下一次构建且过 TTL | 把 TTL 当实时推送 |
| 失败语义 | 暂时失败保留旧值并按 TTL 退避；明确缺失/下线/移出清单立即移除 | 所有异常都保旧，或所有异常都删除 |
| 映射边界 | MCP 自动发现只接远程 http/sse；stdio 走手写或另行扩展 | 把 uvx 包当远程 MCP 加进 names |
| 端点优先级 | frontendEndpoints → backendEndpoints → remoteServerConfig.frontEndpointConfigList | 只看第一层忽略静态远程定义 |
| 密钥边界 | 使用 ${ENV} 占位并只存占位符；缺省变量按空串，不打印 Key/URL/响应体 | 把 API Key 明文放 Nacos 或日志 |
| 管理面与运行面分权 | Nacos 可见范围只管发现；运行时加载由 enabled + 允许清单决定 | 把 PUBLIC 当自动授权 |
| 工具名 | Nacos 来源默认 prefixToolNames=true，server key 清洗稳定 | 与内置工具重名导致静默覆盖 |
| 控制台展示 | toolSpec 是静态快照，不等于 live tools/list；回填后需把 latest 指向新版本并回读端点 | 只发新版本不看 latest 与端点 |
| 部署一致性 | 涉及本机 sidecar 的 MCP，Nacos 清单与每台主机进程必须一起核对 | 只发 Nacos 或只起进程一边 |

治理的目标不是让 Nacos 接管所有运行时行为，而是把“哪些定义允许进入、什么时候进入、进入失败怎么办、哪些边界不允许越过”写成可检查的代码。

Prompt 的订阅与渲染校验、Skill 的只读仓库与 TTL、MCP 的允许清单与映射/降级，分别落在不同模块，却遵守同一组约束：控制面可热更，数据面只读、可缓存、可降级、边界清晰、不把密钥和异常原文带进对话。

## 八、结论与下一步

- Nacos 动态 AI 资源的难点不在控制台操作，而在把控制面定义接到运行时数据面的那条代码路径；
- Prompt 要防坏模板与变量丢失；
- Skill 要守住只读与工作区优先级；
- MCP 要把远程端点、鉴权、工具名、缓存和失败语义映射对；
- 把配置、缓存、缺失判定与真实故障逐条对齐之后，热更新才从“看起来可用”变成可排障、可回滚、可复现的运行时能力。

代码基线见仓库 main（32b67c3）；三条链路的落地细节分别在 docs/prompt-nacos-落地.md、docs/nacos-skill-runtime-落地.md、docs/nacos-mcp-discovery-落地.md、docs/bailian-model-provider-落地.md、docs/howtocook-mcp-落地.md。下一篇回到正式主线：文档入库的切块、异步状态与双写。


## CSDN 补充一：缓存刷新与合并的关键代码

CachedNacosMcpServers 的两个方法决定了全部降级语义。以下代码按仓库实现摘录，省略了日志与非法入参分支：

```java
public Map<String, McpServerConfig> getServers() {
    AgentRuntimeProperties.NacosRegistry config = nacosConfig();
    if (config == null || !config.isEnabled()) {
        synchronized (monitor) { entries.clear(); }
        return Map.of();
    }
    List<String> names = allowedNames(config);
    if (names.isEmpty()) {
        synchronized (monitor) { entries.clear(); }
        return Map.of();
    }
    long ttlMillis = Math.max(1L, config.getCacheTtlSeconds()) * 1000L;
    Map<String, McpServerConfig> result = new LinkedHashMap<>();
    synchronized (monitor) {
        Set<String> allowed = new LinkedHashSet<>(names);
        entries.keySet().removeIf(name -> !allowed.contains(name));
        long now = nowMillis.getAsLong();
        for (String name : names) {
            Entry entry = entries.get(name);
            if (entry == null || now - entry.checkedAt >= ttlMillis) {
                entry = refresh(name, entry, now);
                entries.put(name, entry);
            }
            if (entry.config != null) { result.put(name, entry.config); }
        }
    }
    return Map.copyOf(result);
}
```

refresh(name, previous, now) 的失败分支是：

```java
try {
    Optional<McpServerConfig> loaded = loader.load(name);
    if (loaded != null && loaded.isPresent() && loaded.get() != null) {
        return new Entry(loaded.get(), now);
    }
    LOG.warning("nacos mcp unavailable or has no supported remote endpoint, skipped: name=" + name);
    return new Entry(null, now);
} catch (Exception error) {
    if (previous != null && previous.config != null) {
        LOG.warning("nacos mcp refresh failed, keeping cached server: name=" + name
                + ", cause=" + error.getClass().getSimpleName());
        return new Entry(previous.config, now);
    }
    LOG.warning("nacos mcp fetch failed, skipped: name=" + name
            + ", cause=" + error.getClass().getSimpleName());
    return new Entry(null, now);
}
```

这里 now 同时写入成功与失败分支的 Entry，即“失败也计一次检查”；下一轮只有超过 TTL 才重试。NacosMcpLoader 在 Provider 层的实现负责区分 NacosException.NOT\_FOUND 与其它异常：前者返回 Optional.empty()，后者向上抛，由缓存层保留旧值。NacosMcpServerMapper.toConfig(detail) 中，缺省 URL、headers 展开与固定字段如下：

```java
config.setTransport(chosen.transport);
config.setUrl(McpToolsConfigFactory.resolve(chosen.url, lookup));
Map<String, String> headers = mergeHeaders(configHeaders, chosen.headers);
if (!headers.isEmpty()) {
    Map<String, String> resolvedHeaders = new LinkedHashMap<>();
    for (Map.Entry<String, String> header : headers.entrySet()) {
        resolvedHeaders.put(header.getKey(), McpToolsConfigFactory.resolve(header.getValue(), lookup));
    }
    config.setHeaders(resolvedHeaders);
}
config.setRequired(false);
config.setPrefixToolNames(true);
return Optional.of(config);
```

mergeInto(ToolsConfig manual) 的顺序也值得单独核对：manual 的 mcpServers 先放进 LinkedHashMap，随后遍历 discovered。manualServers.containsKey(key) 时跳过 Nacos 项；merged.containsKey(key) 说明两个 Nacos 名称清洗后撞 key，此时追加 serverKey 的短哈希；若仍冲突则跳过。只有 added=true 时才修改或新建 ToolsConfig，否则原样返回手写配置。手写配置的 required、工具前缀与 stdio 设置因此不会被 Nacos 来源覆盖。

## CSDN 补充二：toolSpec 回填与 Nacos 版本操作

Nacos MCP 管理页的「工具列表」是静态 toolSpec，运行时工具列表则由 MCP 客户端 tools/list 得到。回填的完整动作如下：

1. 用已映射的 McpServerConfig 构造 McpClientBuilder.create(name)，按 transport 调用 streamableHttpTransport(url) 或 sseTransport(url)，带上 headers，设置超时；
2. buildAsync().block(Duration) 得到 McpClientWrapper，先 initialize().block(Duration)，再 listTools().block(Duration)；
3. 把 McpSchema.Tool.name() / description() / inputSchema() 转成 McpTool.setName / setDescription / setInputSchema(Map)；JsonSchema 的 type、properties、required、additionalProperties 等字段按需写入 map；
4. 取当前 Nacos 详情的 version 做 patch 自增，复制 protocol / frontProtocol / remoteServerConfig / description，带 McpToolSpecification 调 releaseMcpServer(server, spec, null, null)；
5. 新版本默认 online 但 latest=false。用 Nacos Admin API POST /nacos/v3/admin/ai/mcp/online 传 namespaceId、mcpName、version，把 latest 指向新版本。/force-publish 只接受 draft / reviewing / reviewed，对已经 online 的版本返回 20002 parameter validate error；
6. 回读 GET /nacos/v3/admin/ai/mcp 的 version、versionDetail.is\_latest、toolSpec.tools.size()、remoteServerConfig.frontEndpointConfigList 与 backendEndpoints，不能只看 releaseMcpServer 返回的 id。

![从 tools/list 到 Nacos toolSpec：回填与上线](https://cdn.jsdelivr.net/gh/logosssss/dream-agentscope@main/docs/tutorial/_bonus-02-nacos-ai-resources/assets/fig-04-toolspec-backfill.png)

*从 tools/list 到 Nacos toolSpec：回填与上线*

amap-mcp-server 的 1.0.3 就是只做了新版本与 online、没回读端点的反例：新的 serviceRef 下没有已注册实例，backendEndpoints=\[\]，frontEndpointConfigList=null，运行时映射会返回 empty，工具从对话里消失。修复方式是从 1.0.2 的 backendEndpoints 读取协议、地址、端口与 path（含 key 查询参数），写入新版 frontEndpointConfigList 再发布 1.0.4。howtocook 创建时直接传入 frontEndpointConfigList 与 5 个工具 schema，一次成功；它的 toolSpec 与运行时 tools/list 在验收时逐个核对工具名。

## CSDN 补充三：百炼模型接入与 MCP 鉴权的分层

项目里现有两类百炼模型坐标，不要混用：

| 坐标 | 传输 | 支持的模型 | 密钥/地址 |
|---|---|---|---|
| dashscope:qwen-plus | agentscope-extensions-model-dashscope，百炼原生 text-generation | Qwen 原生文本模型 | DASHSCOPE\_API\_KEY |
| bailian:glm-5.4、bailian:kimi-k3.1-pro、bailian:deepseek-v4.1-flash-1214、bailian:qwen4-35b-a3b | BailianModelProvider → OpenAIChatModel，百炼 OpenAI 兼容模式 | 百炼兼容接口列出的第三方/混合模型 | BAILIAN\_API\_KEY 优先，否则复用 DASHSCOPE\_API\_KEY；BAILIAN\_BASE\_URL 可覆盖默认 https://dashscope.aliyuncs.com/compatible-mode/v1 |

dashscope:glm-5.4 仍会返回 400 url error, please check url！：原生接口不认该模型；必须把管理端的供应方改成 bailian，前端提示文案也补了对应说明。BailianModelProvider 通过 META-INF/services/io.agentscope.core.model.spi.ModelProvider 注册，ModelRegistry.resolve("bailian:glm-5.4") 解析为 OpenAIChatModel，设置 nativeStructuredOutput=false 与 supportsToolChoiceSpecific=false，推理模型会把 reasoning\_content 映射为 ThinkingBlock，正文在推理之后输出。百炼图像 MCP 的 Authorization: Bearer ${DASHSCOPE\_API\_KEY} 是 MCP 端点鉴权，与模型 provider 是两条独立链路：模型 provider 决定“谁来理解需求并决定调用工具”，MCP 端点与 Key 决定“工具客户端能否连上远端服务”。

## CSDN 补充四：三条链路的验证矩阵与部署边界

仓库 main（32b67c3，2026-12-19）的验证矩阵：

| 层 | 验证 | 结果 |
|---|---|---|
| 单元测试 | CachedNacosMcpServersTest 5、NacosMcpServerMapperTest 5、BailianModelProviderTest 5、CachedNacosSkillRepositoryTest 6、AgentRuntimePropertiesTest 等 | 全量 Maven 测试 BUILD SUCCESS，bootstrap 模块 526 个测试、0 fail/0 error、7 skipped |
| 前端 | web-admin vue-tsc -b 与 vite build | 通过；RunsView 新增 Agent 列、ModelsView 提示补充 bailian |
| 真实 Nacos | weather / amap / bailian-image / howtocook 的 getMcpServer 与 tools/list、toolSpec 回填、latest 校验 | latest 版本分别为 1.0.1 / 1.0.4 / 1.0.1 / 1.0.0；工具数 5 / 15 / 3 / 5 |
| 真实模型 | ModelRegistry.resolve("bailian:glm-5.4") 流式输出；Bailian 兼容接口对 glm-5.4、kimi-k3.1-pro、deepseek-v4.1-flash-1214、deepseek-v4.1-flash-1017、qwen4-35b-a3b 的调用 | 均返回 choices；流式返回 ThinkingBlock + 正文 |
| 本地 howtocook | 127.0.0.1:18080/mcp，/health 与 /info | 322 道菜谱，5 个工具注册，前缀 howtocook\_\_mcp\_howtocook\_ |
| 现网部署 | agent-deploy.ps1 -Target full 与 web-admin-dist-scp-deploy.ps1 | Gate 1–5 通过；用户进程与管理进程 /health/live 均为 UP；管理端 /ops/ 200；howtocook-mcp.service systemd active，仅监听 127.0.0.1:18080 |

部署边界需要明确：agent-deploy.ps1 -Target full 负责用户端 web/dist、boot.jar、admin.jar，不覆盖 web-admin 静态；管理端静态需要单独运行 web-admin-dist-scp-deploy.ps1 发到 /opt/dream-saas/ops。涉及本机回环 MCP（howtocook）时，Nacos 清单与每台用户进程主机的 systemd/脚本必须同时核对；只发布 Nacos 定义或只启动 sidecar 都不算完成。Prompt 的 API 发布与变量定义、MCP 新版本的 latest 与端点、Skill 的 ZIP 与白名单是三条不同的发布后核验项，统一用“回读控制面定义 + 运行时实测工具/回答 + 日志关键字”三项验收。
