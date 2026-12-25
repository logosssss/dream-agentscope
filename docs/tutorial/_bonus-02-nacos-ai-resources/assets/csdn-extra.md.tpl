
## CSDN 补充一：缓存刷新与合并的关键代码

`CachedNacosMcpServers` 的两个方法决定了全部降级语义。以下代码按仓库实现摘录，省略了日志与非法入参分支：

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

`refresh(name, previous, now)` 的失败分支是：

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

这里 `now` 同时写入成功与失败分支的 `Entry`，即“失败也计一次检查”；下一轮只有超过 TTL 才重试。`NacosMcpLoader` 在 Provider 层的实现负责区分 `NacosException.NOT_FOUND` 与其它异常：前者返回 `Optional.empty()`，后者向上抛，由缓存层保留旧值。`NacosMcpServerMapper.toConfig(detail)` 中，缺省 URL、headers 展开与固定字段如下：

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

`mergeInto(ToolsConfig manual)` 的顺序也值得单独核对：`manual` 的 `mcpServers` 先放进 `LinkedHashMap`，随后遍历 `discovered`。`manualServers.containsKey(key)` 时跳过 Nacos 项；`merged.containsKey(key)` 说明两个 Nacos 名称清洗后撞 key，此时追加 `serverKey` 的短哈希；若仍冲突则跳过。只有 `added=true` 时才修改或新建 `ToolsConfig`，否则原样返回手写配置。手写配置的 `required`、工具前缀与 stdio 设置因此不会被 Nacos 来源覆盖。

## CSDN 补充二：toolSpec 回填与 Nacos 版本操作

Nacos MCP 管理页的「工具列表」是静态 `toolSpec`，运行时工具列表则由 MCP 客户端 `tools/list` 得到。回填的完整动作如下：

1. 用已映射的 `McpServerConfig` 构造 `McpClientBuilder.create(name)`，按 transport 调用 `streamableHttpTransport(url)` 或 `sseTransport(url)`，带上 headers，设置超时；
2. `buildAsync().block(Duration)` 得到 `McpClientWrapper`，先 `initialize().block(Duration)`，再 `listTools().block(Duration)`；
3. 把 `McpSchema.Tool.name() / description() / inputSchema()` 转成 `McpTool.setName / setDescription / setInputSchema(Map)`；`JsonSchema` 的 `type`、`properties`、`required`、`additionalProperties` 等字段按需写入 map；
4. 取当前 Nacos 详情的 `version` 做 patch 自增，复制 `protocol / frontProtocol / remoteServerConfig / description`，带 `McpToolSpecification` 调 `releaseMcpServer(server, spec, null, null)`；
5. 新版本默认 `online` 但 `latest=false`。用 Nacos Admin API `POST /nacos/v3/admin/ai/mcp/online` 传 `namespaceId`、`mcpName`、`version`，把 latest 指向新版本。`/force-publish` 只接受 `draft / reviewing / reviewed`，对已经 `online` 的版本返回 `20002 parameter validate error`；
6. 回读 `GET /nacos/v3/admin/ai/mcp` 的 `version`、`versionDetail.is_latest`、`toolSpec.tools.size()`、`remoteServerConfig.frontEndpointConfigList` 与 `backendEndpoints`，不能只看 `releaseMcpServer` 返回的 id。

![从 tools/list 到 Nacos toolSpec：回填与上线](assets/fig-04-toolspec-backfill.png)

`amap-mcp-server` 的 1.0.3 就是只做了新版本与 online、没回读端点的反例：新的 `serviceRef` 下没有已注册实例，`backendEndpoints=[]`，`frontEndpointConfigList=null`，运行时映射会返回 empty，工具从对话里消失。修复方式是从 1.0.2 的 `backendEndpoints` 读取协议、地址、端口与 path（含 `key` 查询参数），写入新版 `frontEndpointConfigList` 再发布 1.0.4。`howtocook` 创建时直接传入 `frontEndpointConfigList` 与 5 个工具 schema，一次成功；它的 `toolSpec` 与运行时 `tools/list` 在验收时逐个核对工具名。

## CSDN 补充三：百炼模型接入与 MCP 鉴权的分层

项目里现有两类百炼模型坐标，不要混用：

| 坐标 | 传输 | 支持的模型 | 密钥/地址 |
|---|---|---|---|
| `dashscope:qwen-plus` | `agentscope-extensions-model-dashscope`，百炼原生 text-generation | Qwen 原生文本模型 | `DASHSCOPE_API_KEY` |
| `bailian:glm-5.4`、`bailian:kimi-k3.1-pro`、`bailian:deepseek-v4.1-flash-1214`、`bailian:qwen4-35b-a3b` | `BailianModelProvider` → `OpenAIChatModel`，百炼 OpenAI 兼容模式 | 百炼兼容接口列出的第三方/混合模型 | `BAILIAN_API_KEY` 优先，否则复用 `DASHSCOPE_API_KEY`；`BAILIAN_BASE_URL` 可覆盖默认 `https://dashscope.aliyuncs.com/compatible-mode/v1` |

`dashscope:glm-5.4` 仍会返回 400 `url error, please check url！`：原生接口不认该模型；必须把管理端的供应方改成 `bailian`，前端提示文案也补了对应说明。`BailianModelProvider` 通过 `META-INF/services/io.agentscope.core.model.spi.ModelProvider` 注册，`ModelRegistry.resolve("bailian:glm-5.4")` 解析为 `OpenAIChatModel`，设置 `nativeStructuredOutput=false` 与 `supportsToolChoiceSpecific=false`，推理模型会把 `reasoning_content` 映射为 `ThinkingBlock`，正文在推理之后输出。百炼图像 MCP 的 `Authorization: Bearer ${DASHSCOPE_API_KEY}` 是 MCP 端点鉴权，与模型 provider 是两条独立链路：模型 provider 决定“谁来理解需求并决定调用工具”，MCP 端点与 Key 决定“工具客户端能否连上远端服务”。

## CSDN 补充四：三条链路的验证矩阵与部署边界

仓库 `main`（`32b67c3`，2026-12-19）的验证矩阵：

| 层 | 验证 | 结果 |
|---|---|---|
| 单元测试 | `CachedNacosMcpServersTest` 5、`NacosMcpServerMapperTest` 5、`BailianModelProviderTest` 5、`CachedNacosSkillRepositoryTest` 6、`AgentRuntimePropertiesTest` 等 | 全量 Maven 测试 `BUILD SUCCESS`，bootstrap 模块 526 个测试、0 fail/0 error、7 skipped |
| 前端 | `web-admin` `vue-tsc -b` 与 `vite build` | 通过；RunsView 新增 Agent 列、ModelsView 提示补充 `bailian` |
| 真实 Nacos | weather / amap / bailian-image / howtocook 的 `getMcpServer` 与 `tools/list`、toolSpec 回填、latest 校验 | latest 版本分别为 1.0.1 / 1.0.4 / 1.0.1 / 1.0.0；工具数 5 / 15 / 3 / 5 |
| 真实模型 | `ModelRegistry.resolve("bailian:glm-5.4")` 流式输出；Bailian 兼容接口对 glm-5.4、kimi-k3.1-pro、deepseek-v4.1-flash-1214、deepseek-v4.1-flash-1017、qwen4-35b-a3b 的调用 | 均返回 `choices`；流式返回 `ThinkingBlock` + 正文 |
| 本地 howtocook | `127.0.0.1:18080/mcp`，`/health` 与 `/info` | 322 道菜谱，5 个工具注册，前缀 `howtocook__mcp_howtocook_` |
| 现网部署 | `agent-deploy.ps1 -Target full` 与 `web-admin-dist-scp-deploy.ps1` | Gate 1–5 通过；用户进程与管理进程 `/health/live` 均为 `UP`；管理端 `/ops/` 200；`howtocook-mcp.service` systemd active，仅监听 `127.0.0.1:18080` |

部署边界需要明确：`agent-deploy.ps1 -Target full` 负责用户端 `web/dist`、`boot.jar`、`admin.jar`，不覆盖 `web-admin` 静态；管理端静态需要单独运行 `web-admin-dist-scp-deploy.ps1` 发到 `/opt/dream-saas/ops`。涉及本机回环 MCP（howtocook）时，Nacos 清单与每台用户进程主机的 systemd/脚本必须同时核对；只发布 Nacos 定义或只启动 sidecar 都不算完成。Prompt 的 API 发布与变量定义、MCP 新版本的 latest 与端点、Skill 的 ZIP 与白名单是三条不同的发布后核验项，统一用“回读控制面定义 + 运行时实测工具/回答 + 日志关键字”三项验收。
