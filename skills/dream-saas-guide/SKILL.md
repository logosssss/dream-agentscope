---
name: dream-saas-guide
description: Dream-SaaS 平台使用指南：介绍智能搭子、知识库问答（RAG）、知识库管理、RAG 评测与文档站入口，以及调用对话 API 和解析 SSE 流式事件的关键约定。
metadata:
  version: 1.0.0
---

# Dream-SaaS 使用指南

本 Skill 帮助 AI 助手与接入方快速了解 Dream-SaaS 的页面入口、对话 API 和流式事件约定。

## 何时使用

- 用户问 Dream-SaaS 有哪些功能、如何进入某个页面。
- 用户要接入平台 API、发送对话、处理流式回答或排查调用问题。
- 用户问知识库、RAG、评测与文档站之间的关系。

## 页面入口

| 入口 | 路径 | 用途 |
| --- | --- | --- |
| 智能搭子 | `/companion` | 通用对话；可检索平台设计/架构文档并通过 `docs_search` 给出文档链接 |
| 知识库问答（RAG） | `/rag` | 基于用户已上传的知识库检索并回答，可查看检索详情 |
| 知识库管理 | `/kb` | 创建/重命名知识库，上传与管理 PDF、DOCX、XLSX、PPTX、HTML、纯文本等文档及索引 |
| RAG 评测 | `/eval` | 数据集与用例管理、后台逐题评测、LLM 裁判与人工改判 |
| 使用文档 | `/docs` | 公开只读文档站；单篇文档支持登录后提问 |

## 调用约定

- 浏览器页面走同源 `/api`；外部脚本或服务调用要带调用方令牌 `X-Caller-Token`（不要写进提示词或提交到仓库）。
- 登录用户接口还必须另外带 `Authorization: Bearer <accessToken>`；`X-Caller-Token` 不能替代登录会话。
- 身份以登录会话为准；请求体中的 `tenantId`、`userId`、`systemPrompt` 会被忽略，不要依赖它们。
- 可选请求头 `X-Request-Id` 便于排查问题；响应会回显同一个请求号。
- 业务失败多数是 HTTP 200 + `{ok:false, code, message}`；未登录 401、依赖不可用 503。流式接口的 HTTP 状态码不代表整轮成功，还要看流里的 `error` 事件。

## 对话 API

1. 注册：`POST /api/register`，请求体 `{"accountName":"...","password":"..."}`。
2. 登录：`POST /api/login`，请求体同上；成功取 `data.accessToken`。
3. 智能搭子流式：`POST /api/chat/stream`；API 通道流式：`POST /api/agent/chat/stream`。两者都需要 `X-Caller-Token` 与 `Authorization: Bearer`。
4. 请求体示例：`{"agentId":"companion-v1","sessionId":"my-session-1","text":"你好"}`；知识库问答用 `"agentId":"rag-v1"`。同一会话保持相同 `sessionId`。
5. 响应是 `text/event-stream`：每帧有递增 `id`、`event` 事件名、`data` JSON（`{"type":"...","text":"..."}`）。增量与结束帧的处理方式见参考文件。

更完整的请求与 SSE 事件速查见 [references/api-quickstart.md](references/api-quickstart.md)。
