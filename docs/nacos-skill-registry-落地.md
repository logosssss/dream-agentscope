# Nacos Skill 管理（Skill Registry）目录登记落地

状态：**已完成**（2026-12-19）

> 背景：Nacos 控制台 `dream-agentScope` 命名空间的「AI 注册中心 → Skill 管理」为空。本次目标是把 Skill 管理页面真正用起来：上传并管理一个平台 Skill，在列表/详情/版本/下载链路可用；**不改 Agent 运行时**，不把 Skill 接入 `load_skill`，也不改变 `docs/skills-落地.md`、`docs/skills-curator-落地.md` 已锁的 `disableDynamicSkills`、工作区 skill、manifest/curator 约定。

## 一、已确认的决策

| 项 | 结论 |
|---|---|
| 一期验收范围 | 在 `dream-agentScope` 的「Skill 管理」能看到并管理 `dream-saas-guide`：上传、版本、发布、下载；不要求 Agent 运行时加载 Nacos Skill |
| Skill 名称 / 版本 | `dream-saas-guide`（小写字母、数字、连字符，≤64）；初始版本 `1.0.0`，在 `SKILL.md` frontmatter 的 `metadata.version` 声明 |
| 内容 | 平台使用指南：页面入口（智能搭子/知识库问答/知识库管理/RAG 评测/文档站）、对话 API 约定与 SSE 事件速查；不含服务器地址/密钥/部署运维内容 |
| 包结构 | ZIP 根目录 `SKILL.md` + `references/api-quickstart.md`（UTF-8）；上传包与仓库源稿保持一致；Nacos 下载包会带 `dream-saas-guide/` 外层目录，属 Nacos 导出形态 |
| 源稿与维护 | 仓库保存源稿目录 `skills/dream-saas-guide/`（明确是 **Nacos 上传源稿，不是 Agent 运行时种子**，不写入用户工作区）；首次上传后 **Nacos 控制台是唯一编辑/发布源**，仓库不自动同步；后续改稿在控制台编辑/发布新版本（或发新版源稿后手工上传，需同步版本号） |
| 上传执行 | 本次用现有 Nacos 管理员账号上传，首次上传自动发布 `1.0.0`；后续不建发布脚本/不接自动同步 |
| 可见范围 | `PUBLIC`（Nacos 3.3 的 Skill 默认 scope 是 `PRIVATE`；上传后通过 scope 接口显式改为 `PUBLIC`） |
| 交付物 | 源稿目录、ZIP 上传包、本文档、`docs/INDEX.md` 索引；不改运行时代码、不部署 |

> 此 Skill 是平台目录资源，不属于运行中的某个 Agent；本轮不把它挂到智能搭子/RAG，也不涉及 `docs/skills-落地.md` 的运行时 skill 面。

## 二、仓库交付物

- 源稿： [skills/dream-saas-guide/SKILL.md](../skills/dream-saas-guide/SKILL.md)（frontmatter `name`、`description`、`metadata.version: 1.0.0`）
- 参考： [skills/dream-saas-guide/references/api-quickstart.md](../skills/dream-saas-guide/references/api-quickstart.md)
- 上传包： [docs/downloads/dream-saas-guide-1.0.0.zip](./downloads/dream-saas-guide-1.0.0.zip)，ZIP 根目录为 `SKILL.md`、`references/api-quickstart.md`

## 三、上传与发布记录（2026-12-19）

1. 源稿目录按 ZIP 打包（`SKILL.md` 在根、`references/` 为资源）。
2. 用 Nacos 管理员账号调用管理接口上传：
   - `POST /nacos/v3/admin/ai/skills/upload`（multipart：`namespaceId=dream-agentScope`、`file=ZIP`、`autoPublishIfNew=true`、`commitMsg`）；
   - 返回 `{"code":0,"data":"dream-saas-guide","message":"success"}`。
3. 上传后检查列表发现 Nacos 3.3 对 Skill 的默认 scope 是 `PRIVATE`，按本次决策改为 `PUBLIC`：
   - `PUT /nacos/v3/admin/ai/skills/scope`（`namespaceId=dream-agentScope`、`skillName=dream-saas-guide`、`scope=PUBLIC`）。
4. 若上传时 `autoPublishIfNew` 未生效或控制台配置了审核流程，再依次调用：
   - `POST /nacos/v3/admin/ai/skills/submit`（`namespaceId`、`skillName`、`version`）；
   - `POST /nacos/v3/admin/ai/skills/publish`（`namespaceId`、`skillName`、`version`）。

> 不要手工改 `.env` 或把 Nacos 管理员口令写进文档/Skill；本次执行仅使用环境变量里的现有凭据，不打印密钥。

## 四、验收结果

- **Nacos 管理列表**（`GET /nacos/v3/admin/ai/skills/list?namespaceId=dream-agentScope`）：`totalCount=1`；`name=dream-saas-guide`；`scope=PUBLIC`；`enable=true`；`onlineCnt=1`；`labels.latest=1.0.0`；`editingVersion=null`、`reviewingVersion=null`；`frontMatter` 中 `name`、`description`、`version` 与 `metadata.version` 均为预期值。
- **下载校验**（`GET /nacos/v3/client/ai/skills?namespaceId=dream-agentScope&name=dream-saas-guide`）：HTTP 200，`X-Nacos-Skill-Resolved-Version: 1.0.0`；ZIP 可打开，包含 `dream-saas-guide/SKILL.md` 与 `dream-saas-guide/references/api-quickstart.md`（Nacos 导出时带 skill 名外层目录）。
- **运行时**：未验证、未接入；现有 Agent 启动/问答不读取该 Skill，符合一期范围。
- **文档**：`DocsLinkTest` 通过（见本次提交前验证）。

## 五、后续怎么维护

- **改内容（推荐走控制台）**：Nacos `dream-agentScope` → AI 注册中心 → Skill 管理 → `dream-saas-guide` → 编辑/上传新版本 → 提交发布；发布完成后确认 `latest` 指向新版本。`SKILL.md` 的 `metadata.version`（或上传时的 `targetVersion`）与版本号保持一致。
- **仓库源稿只作初始留档**：如果后续在控制台改了内容，仓库 `skills/dream-saas-guide/` 不会自动同步，属于已知约定；需要重新归档时再手工导出/更新并升版本。
- **下载计数**：Nacos 下载会增加 `downloadCount`，不参与版本变更。

## 六、明确不做 / 二期

- 不接 Agent 运行时从 Nacos 加载 Skill（不启用动态 skill、不改 `disableDynamicSkills`、不写用户工作区种子、不改 load_skill 面）；若将来要做，需要另开 grill，重新设计权限、租户隔离、缓存/订阅、审计与版本策略。
- 不做仓库→Nacos 自动同步/发布脚本；不做 AgentSpec 管理。
- 不把敏感信息（服务器 IP/密钥/部署运维指令）放入 Skill；`dream-agentscope-deploy` 这类内部运维 Skill 不在本期上传。

## 七、参考

- Nacos 官方文档：[Skill 管理](https://nacos.io/docs/latest/manual/user/ai/skill-registry/)
- Nacos 官方文档：[Skill 规范](https://github.com/alibaba/nacos/blob/develop/specs/zh-cn/ai/skill-spec.md)
- AgentScope 文档：[技能（Skill）](https://java.agentscope.io/v2/zh/docs/harness/skill)
