# 百炼第三方模型接入（provider `bailian:`，OpenAI 兼容模式）

状态：**已完成**（2026-12-19）

## 背景

百炼平台除了 Qwen，还提供 `glm-5.4`、`kimi-k3.1-pro`、`deepseek-v4.1-flash-1214`、`deepseek-v4.1-flash-1017`、`qwen4-35b-a3b` 等模型（OpenAI 兼容接口 `/compatible-mode/v1`）。项目原有 `dashscope:` provider（`agentscope-extensions-model-dashscope`）走的是百炼 **原生 text-generation 接口**，只支持 Qwen 原生模型；把 `glm-5.4` 配成 `dashscope:glm-5.4` 时，百炼返回 HTTP 400 `InvalidParameter: url error, please check url！`。

## 扩展内容

- 新增依赖：`agentscope-extensions-model-openai`（版本随 `${agentscope.version}=2.0.5`，根 `dependencyManagement` 与 `agent-runtime/pom.xml` 已加）。
- 新增 `com.zhu.runtime.infrastructure.model.BailianModelProvider implements ModelProvider`：
  - provider id：`bailian`；坐标格式 `bailian:模型名`，如 `bailian:glm-5.4`；
  - 底层用 `OpenAIChatModel` 调百炼 OpenAI 兼容接口，默认 base URL：
    `https://dashscope.aliyuncs.com/compatible-mode/v1`；
  - API Key：优先 `BAILIAN_API_KEY`，否则复用 `DASHSCOPE_API_KEY`；base URL 可用 `BAILIAN_BASE_URL` 或 `DASHSCOPE_COMPATIBLE_BASE_URL` 覆盖；
  - 统一使用 `OpenAIChatFormatter`、`nativeStructuredOutput=false`、`supportsToolChoiceSpecific=false`，模型上下文窗口先按已知模型表查，查不到按 128000；
  - 通过 `META-INF/services/io.agentscope.core.model.spi.ModelProvider` 注册进 AgentScope `ModelRegistry`，因此 `HarnessAgent.Builder.model("bailian:glm-5.4")` 可直接解析。
- 原有 `dashscope:qwen-plus` 原生接口保持不变；**`dashscope:glm-5.4` 仍无效**，第三方模型请把管理端「供应方」改成 `bailian`。

## 管理端配置

在「模型 → 配置」：

| 配置 ID | 模型 | 供应方（英文） | 租户范围 | 运行时坐标 |
|---|---|---|---|---|
| `bailian-glm-5.4`（自取） | `glm-5.4` | `bailian` | 留空（全局） | `bailian:glm-5.4` |
| `bailian-kimi-k3.1-pro` | `kimi-k3.1-pro` | `bailian` | 留空 | `bailian:kimi-k3.1-pro` |
| `bailian-deepseek-v4.1-flash-1214` | `deepseek-v4.1-flash-1214` | `bailian` | 留空 | `bailian:deepseek-v4.1-flash-1214` |
| `bailian-qwen4-35b-a3b` | `qwen4-35b-a3b` | `bailian` | 留空 | `bailian:qwen4-35b-a3b` |

先停用旧的 `dashscope:glm-5.4` 行，避免同时启用被选中；只保留一个租户/全局启用配置。`qwen-image-2.1-pro` 是视觉/图片模型，不是聊天模型，聊天请继续用 `bailian-image` 的 MCP 工具。

## 验证

- 真实调用百炼 `/compatible-mode/v1/chat/completions`（`max_tokens=1`）：
  - `glm-5.4`、`kimi-k3.1-pro`、`deepseek-v4.1-flash-1214`、`deepseek-v4.1-flash-1017`、`qwen4-35b-a3b` 均返回 `choices`（OK）；
  - 返回中带 `reasoning_content`（推理内容），模型正常输出需要足够 max_tokens。
- 真实 ServiceLoader 解析：`ModelRegistry.resolve("bailian:glm-5.4")` 成功，流式返回 `ThinkingBlock` + 文本「你好」；临时冒烟测试已删除。
- 单测：`BailianModelProviderTest` 5 个通过（providerId/supports、默认复用 `DASHSCOPE_API_KEY`、独立 `BAILIAN_API_KEY` 与 base URL 覆盖、缺 Key/空模型名/非 bailian 坐标拒绝、ServiceLoader 注册）。
- 修改了依赖与 provider 后需重启本地 `BootstrapApplication` 加载新代码；模型配置可在管理端随时停用/恢复，无需重启。

## 相关文件

- `pom.xml`、`agent-core/agent-runtime/pom.xml`
- `agent-core/agent-runtime/src/main/java/com/zhu/runtime/infrastructure/model/BailianModelProvider.java`
- `agent-core/agent-runtime/src/main/resources/META-INF/services/io.agentscope.core.model.spi.ModelProvider`
- `agent-core/agent-runtime/src/test/java/com/zhu/runtime/infrastructure/model/BailianModelProviderTest.java`
- `web-admin/src/views/ModelsView.vue`（提示文案补充 `bailian`）
