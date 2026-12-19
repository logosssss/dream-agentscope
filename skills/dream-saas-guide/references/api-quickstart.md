# Dream-SaaS API 速查

## 鉴权

| 请求头 | 何时需要 | 说明 |
| --- | --- | --- |
| `Content-Type: application/json` | JSON 请求 | 聊天、登录等接口 |
| `X-Caller-Token` | 所有 `/api/**` 调用 | 平台调用方令牌，向管理员获取；不要写进提示词或提交到仓库 |
| `Authorization: Bearer <accessToken>` | 登录后的用户接口 | 由 `/api/login` 返回；不能只带 `X-Caller-Token` 代替 |
| `X-Request-Id` | 可选 | 便于排查；响应会回显 |

请求体里的 `tenantId`、`userId`、`systemPrompt` 会被忽略，身份只来自登录会话。

## 1. 注册 / 登录

```bash
# 注册（成功直接返回登录载荷）
curl -sS -X POST 'https://www.dream-saas.com/api/register' \
  -H 'Content-Type: application/json' \
  -H 'X-Caller-Token: <CALLER_TOKEN>' \
  -d '{"accountName":"demo-user","password":"<PASSWORD>"}'

# 登录
curl -sS -X POST 'https://www.dream-saas.com/api/login' \
  -H 'Content-Type: application/json' \
  -H 'X-Caller-Token: <CALLER_TOKEN>' \
  -d '{"accountName":"demo-user","password":"<PASSWORD>"}'
```

成功响应外层是 `{ok:true, code, message, data}`，登录时 `data` 含 `accessToken`、`expiresIn`、`tenantId`、`userId`、`displayName`。

## 2. 流式对话

```bash
curl -N -sS -X POST 'https://www.dream-saas.com/api/chat/stream' \
  -H 'Content-Type: application/json' \
  -H 'Accept: text/event-stream' \
  -H 'X-Caller-Token: <CALLER_TOKEN>' \
  -H 'Authorization: Bearer <ACCESS_TOKEN>' \
  -d '{"agentId":"companion-v1","sessionId":"demo-session-1","text":"你好"}'
```

- 智能搭子：`POST /api/chat/stream`，`agentId` 用 `companion-v1`。
- 知识库问答：同一路径，`agentId` 用 `rag-v1`。
- API 通道：`POST /api/agent/chat/stream`（请求体相同，鉴权相同）。
- `sessionId` 由调用方指定；同一会话的多轮请求保持同一个 `sessionId`。
- 同步接口：`POST /api/chat` / `POST /api/agent/chat` 返回 `{"ok":...,"data":{...}}`，适合不需要流式输出或脚本测试。

## 3. SSE 帧格式

每帧形如：

```text
id:1
event:text_block_delta
data:{"type":"text_block_delta","text":"你"}

```

- `id`：从 1 开始单调递增，可用于发现重复帧/缺口；**当前不做断点续传**，不要依赖 `Last-Event-ID` 重放。
- `event`：事件名，与 `data.type` 相同。
- `data`：JSON，字段 `type`、`text`。

| `event` / `type` | 含义 | 客户端处理 |
| --- | --- | --- |
| `text_block_delta` | 模型正文增量 | `text` 追加到当前回答 |
| `agent_result` | 结束态全文 | 用 `text` **整段替换**当前回答，不要接在增量后面 |
| `generating` | 正在生成但本帧没有新正文（兼作心跳） | 保持加载状态，不追加文本 |
| `tool_call_start` | 开始调用工具 | `text` 只有工具名，没有参数 |
| `require_user_confirm` | 等待用户确认工具 | `text` 是逗号分隔的工具名列表 |
| `error` | 本轮失败 | `text` 是错误码；已生成内容可保留并提示失败 |
| `knowledge_retrieval` | 一次知识检索的详情（RAG） | `text` 是 JSON，包含查询词、命中列表、向量/rerank 分数 |
| `unknown` | 框架未翻译的事件名 | 只保留类型，不猜语义 |

示例解析逻辑：

1. 收到 `text_block_delta`：`answer += text`。
2. 收到 `agent_result`：`answer = text`，结束本轮（可作为最终答案）。
3. 收到 `generating`：忽略文本，继续等待。
4. 收到 `error`：停止等待，提示错误码。
5. 忽略未知 `event`，保持兼容。

## 4. 常见错误排查

| 现象 | 排查方向 |
| --- | --- |
| HTTP 401 / 未登录 | 是否带了有效 `Authorization: Bearer <accessToken>`，以及 `X-Caller-Token` |
| HTTP 200 但 `ok:false` | 看响应里的 `code` / `message`；业务失败多数这样返回 |
| HTTP 503 | 依赖暂不可用，稍后重试或联系管理员 |
| 流式连接成功但最后报错 | 不仅看 HTTP 状态码，还要看是否收到 `error` 事件 |
| 问题定位 | 带上 `X-Request-Id`（如调用方传了），方便管理员按请求号查运行记录 |

平台设计、架构与落地记录可到公开文档站 `/docs` 查看。
