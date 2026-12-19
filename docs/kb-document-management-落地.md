# 知识库文档管理增强（增删改查 / 页面）落地

状态：**已完成**（2026-12-19）

> 背景：`/kb` 原先只能建库/删库、展开库后写入或上传文档、重试与删除；列表不能搜索筛选，文档看不到全文、改不了标题或正文。
> 本次只增强 `/kb` 的自有知识库文档管理；公开只读 `/docs` 站点、文件上传多格式抽取与大小上限不动。

## 一、后端

| 能力 | 接口 / 位置 | 说明 |
|---|---|---|
| 读最新正文 | `GET /api/kb/documents/{docId}/content` | 返回 `KnowledgeDocumentContent`：docId / version / kbId / agentId / title / status / errorMsg / content / createdAt / updatedAt。只读最新一版（含归档前的当前版），只读本人本租户；找不到或别人的按 `NOT_FOUND` |
| 知识库重命名 | `PUT /api/kb/{kbId}`，body `{name}` | 名称非空且 trim 后 ≤128 字；只改 `kb_knowledge_base.name`，不换归属 Agent、不动文档 / 切块 / 向量。`KnowledgeRepository.renameBase` + `KbKnowledgeBaseMapper.renameOwned`（XML update），归属条件 `kb_id + tenant_id + user_id` |
| 文档“改” | 沿用现有 `POST /api/kb/documents` 带 `docId` | 服务端生成新版本（`version+1`），旧 SUCCESS 版本改 ARCHIVED（旧切块不参与检索），新版本 PENDING 后异步重新索引。文件上传的文档编辑时展示已抽取文本，保存为纯文本新版本 |

## 二、前端 `/kb`

- 知识库表格：名称 / 归属 Agent / 创建时间；顶部建库（库名 + 归属 Agent 下拉，仅列注册了 `knowledgeBase` 的 Agent，默认 `companion-v1`）。
- 展开库：
  - 统计条：文档总数 / 已索引 / 处理中（PENDING + PROCESSING）/ 失败；重命名弹窗；删除库二次确认（级联删除文档、切块、对象）。
  - 工具条：标题搜索（标题 + docId，忽略大小写）、状态筛选（全部 / 已索引 / 待索引+索引中 / 失败）、刷新文档、新建文档、上传文件。
  - 文档表格：标题（含 docId）、状态彩色标签 + 失败原因、版本、操作（查看 / 编辑 / 重试 / 删除二次确认）。搜索、筛选、分页（每页 10 条）都在前端对已加载的最新列表计算；后端无新增列表参数。
  - 查看弹窗：标题、版本、状态、更新时间、失败原因与当前正文（纯文本 `pre`，长文可滚动）。
  - 编辑 / 新建弹窗：标题 + 正文；编辑保存带 `docId` 生成新版本；校验正文非空、标题 ≤255、正文 UTF-8 字节数不超过 `/api/kb/limits` 返回的 `maxContentBytes`。
  - 上传弹窗：可选标题 + 单文件；扩展名白名单与多格式抽取器一致；上传前校验 `maxFileBytes` 与格式；服务端拒绝文案映射中文（格式不支持、解析失败、无文本、超大小）。
  - 轮询：当前库仍有 PENDING/PROCESSING 文档时每 3 秒重拉文档列表，最多 20 次；展开其它库或卸载时停表。
- 接口封装：`web/src/shared/api/knowledge-api.ts` 新增 `getKnowledgeDocumentContent`、`renameKnowledgeBase`、`getSessionRetrievals`；`createKnowledgeDocument` 增加可选 `docId`；类型见 `web/src/shared/types/api.types.ts`。

## 三、验证

- 后端全量 `mvn -o test` 通过（新增/更新测试见 `docs/rag-eval-落地.md` 与 `docs/rag-retrieval-details-落地.md`；本块为既有 service 增加两个方法，编译与既有 Knowledge 相关测试全绿）。
- 前端 `vue-tsc -b`、`vite build`、改动文件 `eslint` 通过（本机 vitest 环境问题未跑前端单测）。

## 明确不做

- 不照搬 dream-saas 的文档 CMS / 目录树 / 源码对照 / 分类标签 / 审计 / 版本历史页 / 版本回滚 / 版本 diff / 批量多选 / 批量移动 / 相似文档 / 批量重试。
- 文件上传仅用于新建单文件；编辑是纯文本新版本，不支持重新上传覆盖同一 docId。
- 不新增列表分页接口、不改上传大小与格式白名单。
- 不改公开 `/docs` 站点。

## 后续

- 如需要“每行知识库都显示统计”，可再加聚合计数接口，避免前端逐库拉文档。
- 需要版本历史时，可基于 `kb_document` 已有版本行补只读历史与回滚入口。
