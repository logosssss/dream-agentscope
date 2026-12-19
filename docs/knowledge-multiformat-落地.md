# 知识库多格式上传（PDF / Office / HTML）落地

状态：**已完成**（2026-12-19）

> 背景：知识库上传原先只认 9 种 UTF-8 纯文本（`KnowledgeTextFileReader`，正文上限写死 2MB）。
> 本次让 `/kb` 支持上传常见办公文档；聊天附件那条链路不动；大小上限**全部交给 Nacos 配置**。

## 一、支持范围

| 格式 | 抽取规则 |
|---|---|
| PDF（文字型） | PDFBox 逐页抽；每页前加 `## 第 N 页`，空白页跳过。加密/损坏 → `document parse failed`；抽不出字（扫描件/空）→ `no extractable text` |
| DOCX | POI XWPF：按正文顺序抽段落；表格每行 `列1 \| 列2`（单元格内换行压空格）；空表行跳过 |
| XLSX | POI XSSF：每个 sheet 前 `## 工作表：<名称>`；第一条非空行当表头，之后每条非空行 `列名：值 \| 列名：值`（空值跳过，多出的列 `列N`）；null 值与空 sheet 跳过；公式/日期用 `DataFormatter` 取显示值 |
| PPTX | POI XSLF：每页前 `## 幻灯片 N`；抽该页所有文本形状的文字；表格形状逐行 `列1 \| 列2`；空页跳过；不抽备注与图片 |
| HTML（.html/.htm） | jsoup 解析，删 `script / style / noscript / template`；块级标签之间换行、行内文字空格接续，丢标签属性与图片 |
| 纯文本 | 原 9 种（txt / md / markdown / csv / json / log / yml / yaml / xml）行为不变：UTF-8 解码、拒 NUL、空白拒绝 |

页/工作表/幻灯片标记是**正文里的文本**，随切块与检索摘录进入模型；回答引用仍是 `【来源：标题】`（模型可在正文里提到第几页/哪个 sheet），不新增引用字段。

## 二、抽取时机与结果

- 抽取在**上传请求里同步**完成（`KnowledgeDocumentExtractor.extract`），失败直接 `BAD_REQUEST`、**不落库、不存原件**；
- 成功后沿用现有流程：`upload()` 落 `kb_document`（PENDING）→ 入队 → `registerFileAttachment` 原件进对象存储 + 附件登记；
- 异步 `DocumentIndexExecutor`（切块 500 字/重叠 50、逐块 embedding、写 MySQL 切块 + Milvus 向量、SUCCESS/FAILED）**不变**；
- 抽取器按扩展名分发，MIME 兜底（pdf / docx / xlsx / pptx / html+htm / 文本族）；不认识的扩展名（含 `.doc/.xls/.ppt`、压缩包、图片）→ `unsupported file type`；
- 错误文案统一英文、由前端映射成中文：
  - `unsupported file type` → 不支持的文件格式
  - `document parse failed: <异常类名>` → 文件无法解析（可能已损坏或加密）
  - `no extractable text (scanned or empty document)` → 未抽取到文本（可能是扫描件或空文档，不支持 OCR）
  - `content exceeds 2MB`（按当前上限格式化：整 MB 用 `nMB`，否则 `n bytes`）→ 正文不能超过 X
  - `file exceeds upload size limit` → 文件超过 multipart 上限

## 三、大小上限：全部来自 Nacos

| 上限 | 来源（Nacos） | 热更 | 说明 |
|---|---|---|---|
| 原始文件大小 | `agent-bootstrap-infra.yaml`：`spring.servlet.multipart.max-file-size / max-request-size`（模板改为 20MB） | 否，改后重启 | 仍是唯一来源；不新增代码常量。超限由 Spring 抛 `MaxUploadSizeExceededException`，`AccessExceptionHandler` 转成 `BAD_REQUEST`（HTTP 200 + `ok=false`），不再 500 |
| 粘贴正文 / 抽取后的正文 | `agent-bootstrap.yaml`：`agentscope.knowledge.max-content-bytes`（模板 `2MB`；代码兜底默认 2MB） | **是** | `KnowledgeProperties`（`DataSize`，可写 `2MB` 或纯字节数）；`validate()` 要求 ≥1 字节；Watcher `rebind()` 重绑后立即生效；非法值（如 0）整包拒收回滚 |

- 白名单：`nacos-allowlist.yml` 的 `business.exact` 加 `agentscope.knowledge.max-content-bytes`；
- `deploy/nacos/` 模板已更新；现网/你当前的 Nacos 可自行加这个键（不加用默认 2MB），infra 里的 multipart 按需改大并重启；
- **前端不再写死 2MB**：`GET /api/kb/limits` 返回 `{ maxFileBytes, maxContentBytes }`（需登录）。`maxFileBytes = min(max-file-size, max-request-size)`（按 multipart 实际绑定值；-1 表示不限），`maxContentBytes` 是业务配置；`/kb` 页面进入时与每次上传前拉取，用于选文件/提交前校验与上限提示，拉取失败则不做前端预校验、由后端拒绝。

## 四、改动清单

### 后端（`agent-app/agent-access` 为主）

| 位置 | 改动 |
|---|---|
| `pom.xml`（根）、`agent-access/pom.xml` | 新增 `org.jsoup:jsoup:1.18.3`（根 dependencyManagement）；复用已有 PDFBox 3.0.3、POI 5.2.5 |
| `application/knowledge/KnowledgeDocumentExtractor.java` | 新增：多格式抽取 + 上限检查 + 统一错误 |
| `application/knowledge/KnowledgeTextFileReader.java` | 拆出 `decodeUtf8`（只校验类型/编码/空白，不做大小），`readUtf8` 委托它；聊天附件路径行为不变 |
| `application/knowledge/KnowledgeAppService.java` | 删除写死的 `MAX_CONTENT_BYTES`；注入 `KnowledgeProperties`；`uploadFile` 改调 `KnowledgeDocumentExtractor.extract(..., 当前上限)`；`rejectTooLarge` 改为实例方法、读配置、文案带当前上限 |
| `config/KnowledgeProperties.java`、`config/AccessConfig.java` | 新增 `@ConfigurationProperties(prefix="agentscope.knowledge")`（默认 2MB，`validate()`）并启用绑定 |
| `api/dto/knowledge/KnowledgeLimits.java`、`api/controller/knowledge/KnowledgeController.java` | 新增 `GET /api/kb/limits`；注入 `MultipartProperties` 读取实际 multipart 上限 |
| `api/advice/AccessExceptionHandler.java` | 新增 `MaxUploadSizeExceededException` → `BAD_REQUEST` |
| `agent-app/agent-bootstrap/.../NacosBusinessConfigWatcher.java` | 构造注入 `KnowledgeProperties`；`rebind()` 里 `binder.bind("agentscope.knowledge", ...)` + `validate()` |
| `agent-app/agent-bootstrap/src/main/resources/nacos-allowlist.yml` | business.exact 加 `agentscope.knowledge.max-content-bytes` |
| `deploy/nacos/agent-bootstrap.yaml` | 加 `agentscope.knowledge.max-content-bytes: 2MB` |
| `deploy/nacos/agent-bootstrap-infra.yaml` | multipart `max-file-size` / `max-request-size` 模板改为 `20MB`（原 5MB） |

### 前端（`/kb`）

- `shared/api/knowledge-api.ts`：新增 `getKnowledgeLimits()`；上传接口注释更新为多格式；
- `shared/types/api.types.ts`：新增 `KnowledgeLimits`；
- `platform/knowledge/KnowledgeView.vue`：文件选择 `accept` 扩为 PDF/DOCX/XLSX/PPTX/HTML/文本及其 MIME；删掉 `TEXT_EXTENSIONS` 与 `MAX_DOCUMENT_BYTES`；上限改由 `/api/kb/limits` 驱动（进入页面与每次上传前拉取，失败不挡上传）；新增 `formatBytesLimit`、`fileErrorMessage` 新映射（解析失败、无文字层、超正文/文件上限、不支持格式）；提示文案与按钮「上传文件」；仍为单文件、写入正文/上传后照旧轮询索引状态。

### 测试

- 新增 `KnowledgeDocumentExtractorTest`（10 例）：PDF 多页标记、DOCX 段落+表格、XLSX 表头键值行（空 sheet 跳过）、PPTX 逐页、HTML 去脚本样式与块换行、纯文本保持；不支持类型、损坏 PDF、无文字、超上限带可读数值、上限 ≤0 不检查；样例字节由 PDFBox / POI / 手写 HTML 现场生成。
- 更新 `KnowledgeAppServiceTest`（14 例）：新增「HTML 先抽取再落库（正文里无标签/脚本）」「损坏 PDF 直接拒绝且不落库、不写对象」「粘贴与文件都跟随配置 Bean 的 4 字节上限，不写死 2MB」；原 `MAX_CONTENT_BYTES` 引用改为 `1024 * 1024` 个汉字。
- 新增 `KnowledgeLimitsTest`（5 例）：默认 2MB、`3MB` 绑定到 `DataSize`、0 校验拒绝、Nacos 业务白名单放行、`limits()` 返回 multipart 与业务上限、multipart 超限映射为 `BAD_REQUEST`。
- 定向运行（`-pl agent-app/agent-bootstrap -am -Dtest=KnowledgeDocumentExtractorTest,KnowledgeAppServiceTest,KnowledgeTextFileReaderTest,KnowledgeLimitsTest`）：**31 例，0 失败**。
- 前端 `vue-tsc -b`、`vite build`、改动文件 eslint 通过。
- 全量后端测试 `mvn -o test`（`-Dtestcontainers.version=1.21.3`）：**795 例，0 失败 / 0 错误，7 跳过**（需 Docker 的 Testcontainers 用例）；含 `DocsLinkTest`。

## 五、手工验证步骤

1. 后端重启（用户进程端口已在 `application.yml` 写死为 `8093`；`NACOS_ADDR=…:8848`）。Nacos 业务配置若没加 `agentscope.knowledge.max-content-bytes`，默认 2MB；要测大于 5MB 的原始文件，把 Nacos infra 的 multipart 两项改成 20MB 并重启。
2. 打开 `/kb`，展开一个库，确认顶部提示显示「当前上限：单个文件 X MB，正文 Y MB」（来自接口）。
3. 依次上传 `.json`（或 `.md`）、`.html`、`.docx`、`.xlsx`、`.pptx`、文字型 `.pdf`；每次等状态变为「已索引」。
4. `/rag` 新对话提问文档里的内容（例如表格里的某行、某页特有文字），回答应能命中。
5. 反例：上传扫描版 PDF 或只含脚本的 HTML → 应立刻报中文错误且文档列表不新增；上传 `.doc`/`.zip` → 「不支持的文件格式」；把粘贴正文写到超上限 → 顶部提示的数值一致。
6. 热更：在 Nacos 把 `max-content-bytes` 改小并发布，不用重启，刷新 `/kb` 页面后提示与预校验应使用新值。

## 六、明确不做

- 不做 OCR（扫描件 PDF、图片文字）；不解析老式 `.doc/.xls/.ppt`、压缩包、邮件、EPUB；
- 不做加密 PDF 解密；不做版面还原（PDF 表格变行文本；PPTX 不抽备注/图片）；
- 不把页码/工作表/幻灯片做成独立字段或改造切块、检索工具、前端引用展示（仅文本标记）；
- 不改聊天附件解析（`AttachmentDocumentReader` 仍只 PDF / DOCX / 文本，64K 字截断）；
- 不做批量多选、抽取结果预览/编辑、上传前正文编辑；不改切块大小、embedding 模型、向量集合、索引任务。
