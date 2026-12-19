# Nacos Skill 接入 Agent 运行时（只读外部 Skill 仓库）落地

状态：**已完成**（2026-12-19）

> 背景：Nacos Skill 管理已能上传/发布 `dream-saas-guide`，但此前 Agent 运行时不读 Nacos Skill，运行时只能手工往工作区放 Skill。本次让 **Nacos 配置好并加入允许清单的 Skill，下一轮创建 Agent 时直接可用**；只给智能搭子（`companion-v1`）与知识库问答（`rag-v1`）挂载，echo 与文档问答不挂。这是对 `docs/skills-落地.md` 的一条规范修订：**允许 Nacos 只读外部 Skill 仓库，其余约定不变**（`disableDynamicSkills`、不开 skill_manage/Curator/Promotion/Marketplace 写面、不写用户工作区 `skills/` 种子、不自动同步仓库源稿）。

## 一、已确认的决策

| 项 | 结论 |
|---|---|
| 适用范围 | 平台级共享 Skill，先接智能搭子 + 知识库问答；两者通过 Harness 的 `skillRepository` 挂同一个只读外部仓库；echo / 文档问答不挂 |
| 接入方式 | `HarnessAgent.Builder.skillRepository(AgentSkillRepository)` 加法层（框架优先级：项目全局 < 外部仓库 < 工作区 < 用户命名空间；**工作区同名 Skill 优先**） |
| Nacos 连接 | 复用用户进程现有 `agentscope.nacos.*`（server-addr / namespace / username / password）；不新增账号和密钥；本期仍用现有管理员/应用账号读取 |
| 配置 | Nacos 业务配置 `agent-bootstrap.yaml`：`agentscope.runtime.skills.nacos`，`enabled` **默认 false**、`names` 允许清单（默认空）、`cache-ttl-seconds` 默认 60。`nacos-allowlist.yml` 增加 `agentscope.runtime.skills` 前缀，热更后下一轮创建 Agent 生效 |
| 允许清单 | 不自动发现全部 PUBLIC Skill（Nacos SDK 没有全量列表接口）；只有清单内的 Skill 会加载。本期清单：`dream-saas-guide` |
| 版本与刷新 | 始终读 Nacos `latest`；每个 Skill 独立缓存，**60 秒 TTL**，到期后下一轮构建 Agent 时懒刷新（不另起后台线程、不用 subscribeSkill）；发布新版本/回滚后等待 TTL 生效，无需重启 |
| 失败/下线 | Nacos 暂时失败：保留上次成功缓存（没有缓存则跳过该 Skill），对话照常、不阻断；失败也按 TTL 退避，不会每轮请求都打 Nacos。Nacos 明确 NOT_FOUND/已下线或从允许清单移除：下一轮立即移除旧内容，不再提供。日志只打 Skill 名与异常类型，按 TTL 限频 |
| 安全边界 | 按受信管理员配置处理：只有管理员能在 Nacos 发布并加入允许清单；不新增 Skill 专用危机闸或 Java 内容扫描器；继续遵守既有危机/人格/工具权限闸；动态 Skill 仍 `disableDynamicSkills`，`skill_manage` / Curator / Promotion 不开 |
| 与 Nacos 仓库源稿的关系 | 仓库 `skills/dream-saas-guide/` 只是上传源稿；Nacos 控制台仍是唯一编辑/发布源，仓库不自动同步，运行时不写回仓库 |
| 一期验收 | 用真实 Nacos 凭证构建 Harness Agent 做冒烟：`agent.getSkillRepositories()` 含只读仓库、`getAllSkills()` 返回 `dream-saas-guide`（description、SKILL.md、`references/api-quickstart.md` 均在）、`load_skill*` 工具存在、`HarnessSkillMiddleware.isFrozen()==true`；完整单测通过；本地 `/companion` 与 `/rag` 需重启用户进程后用平台问题实测模型是否按 Skill 回答 |

## 二、实现位置

- `agent-core/agent-runtime/src/main/java/com/zhu/runtime/config/AgentRuntimeProperties.java`
  - 新增 `Skills` / `Nacos` 配置与 `validate()`：TTL >= 1；允许清单里的 Skill 名须符合 `[a-z0-9]+(-[a-z0-9]+)*`、≤64；默认关、空清单、TTL 60。
- `agent-app/agent-bootstrap/src/main/resources/nacos-allowlist.yml`
  - 业务 `prefixes` 增加 `agentscope.runtime.skills`。
- `agent-core/agent-runtime/src/main/java/com/zhu/runtime/infrastructure/agent/`
  - `NacosSkillLoader`：读取缝（取到 / 明确不存在 / 暂时失败）。
  - `CachedNacosSkillRepository implements AgentSkillRepository`：只读缓存仓库；60 秒 TTL 懒刷新、允许清单过滤、失败保留旧值、明确缺失移除、只读 `save/delete` 返回 false。
  - `NacosSkillRepositoryProvider implements DisposableBean`：复用 `agentscope.nacos.*` 建 `AiService`；委托 `io.agentscope.core.nacos.skill.NacosSkillRepository` 下载并解析 Nacos ZIP（自动适配 Nacos 导出 ZIP 的 YAML frontmatter）；`attach(builder)` 只在配置启用、清单非空且客户端可用时挂仓库；退出时 shutdown 客户端。
- `agent-core/agent-runtime/pom.xml`
  - 引入 `agentscope-extensions-nacos-skill:2.0.4` 与 `nacos-client`（core 2.0.5 / nacos-client 3.3.0 由根 dependencyManagement 对齐；真实 Nacos 冒烟已验证解析成功）。
- `agent-products/agent-product-companion/.../CompanionResidentAgentBinding.java` 与 `agent-products/agent-product-rag/.../RagProductModule.java`
  - 通过可选 setter 注入 `NacosSkillRepositoryProvider`，在 `customize(builder)` 调 `nacosSkills.attach(builder)`；手工单测不注入时跳过，不破坏既有测试/装配。**未**在 `HarnessAgentFactory.configureCommon` 或 echo/docs 里挂载。
- **与 docs_search 等业务提示词的优先级**：只在该仓库 `active()`（启用 + 清单非空 + 客户端可用）时，companion/RAG 的 system prompt 末尾追加通用规则 `SKILL_USAGE_HINT`：问题匹配 `<available_skills>` 中的技能时先调用 `load_skill_through_path` 加载 SKILL.md，不要只凭业务提示词里的 docs_search 规则回答平台使用/API 类问题；再用 docs_search 补充设计/架构文档。规则不绑定具体 Skill 名称，后续新增允许清单里的 Skill 同样适用（为解决首次实测搭子只调 `docs_search`、未加载 Skill 的问题）。

> 框架行为提示：Nacos Skill 的参考资源由 Harness `MarketplaceStager` 渐进式缓存到工作区 `.skills-cache/<scope>/.../`（框架自己的缓存目录），不会写入用户 `skills/`，也不会把 Skill 变成用户可编辑的工作区文件。`disableDynamicSkills()` 冻结的是 Skill 列表的构建期快照（每次请求重建 Agent 时仍会从缓存仓库取最新快照）。

## 三、Nacos 配置（当前已写入 `dream-agentScope` 的 `agent-bootstrap.yaml`）

```yaml
agentscope:
  runtime:
    skills:
      nacos:
        enabled: true
        names:
          - dream-saas-guide
        cache-ttl-seconds: 60
```

- 代码默认 `enabled: false`、`names: []`；不启用时不会挂仓库，也不会发起任何 Skill 下载。
- 新增 Skill：先在 Nacos Skill 管理上传并发布，再把名字加入 `names`（Nacos 业务配置可热更，下一轮创建 Agent 生效；若同时改了 TTL 等非法值，整包拒绝并回滚）。
- 下线/禁用：从 `names` 删除或把 `enabled` 设为 false（下一轮立即不挂载/不返回）；Nacos 单条 Skill 下线/删除由仓库明确缺失分支移除。
- 复用 `agentscope.nacos.*`（来自环境变量 `NACOS_ADDR / NACOS_NAMESPACE / NACOS_USERNAME / NACOS_PASSWORD`）；不要把口令写入业务配置或文档。

## 四、验证记录

- 单元测试：`CachedNacosSkillRepositoryTest`（6 个：TTL 内只拉一次、TTL 到刷新、禁用/空清单/移出清单立即不可见、暂时失败保留旧值且 TTL 退避、首次失败为空可恢复、明确缺失移除、只读与 allowlist 不可绕过）；`AgentRuntimePropertiesTest` 新增默认值/非法 TTL/非法名字校验；`NacosStartupConfigSupportTest` 新增 `agentscope.runtime.skills` 白名单；`NacosSkillWiringTest` 校验 companion/RAG 挂载、echo/docs 不挂且 `disableDynamicSkills` 仍在。
- 全量 `mvn -o test`：**BUILD SUCCESS**（bootstrap 524 个测试，0 失败/0 错误，7 跳过）。
- 真实 Nacos 冒烟（临时测试执行后已删除，不进 CI）：用 `.env` 里的 Nacos 连接构建 `NacosSkillRepositoryProvider` → 挂到 Harness Agent → `getAllSkills()` 返回 `dream-saas-guide`，description/SKILL.md/`references/api-quickstart.md` 资源齐全，`load_skill*` 工具存在、skill middleware 为 frozen；验证了真实 Nacos 下载、Nacos 导出 ZIP 的 YAML/资源解析与本项目 AgentScope 2.0.5 兼容。
- 真实模型冒烟（qwen-plus，临时测试执行后已删除）：在挂载 `dream-saas-guide` 的 Harness Agent 上询问「Dream-SaaS 的流式对话接口怎么调用？需要哪些请求头？」，模型会加载 Skill 并回答 `/api/chat/stream`、`X-Caller-Token` 等要点；另验证了 `HarnessSkillMiddleware.onSystemPrompt` 会把该 Skill 注入 `<available_skills>`。
- 模型实际回答验证（需本地重启用户进程后手工做）：
  1. 重启本地 `BootstrapApplication`（加载新代码 + 读取刚写入的 Nacos 业务配置）；
  2. 在 `/companion` 问「Dream-SaaS 的流式对话接口怎么调用？需要哪些请求头？」，或在 `/rag` 问同类平台使用问题；
  3. 观察 Agent 是否调用 `load_skill_through_path` 加载 `dream-saas-guide`，回答包含 `/api/chat/stream`、`X-Caller-Token` + `Authorization: Bearer`、`text_block_delta` 追加 / `agent_result` 整段替换等要点（来自 `references/api-quickstart.md`）；
  4. 再问无关问题（如天气）验证不误触发；把允许清单去掉 `dream-saas-guide` 等约 60 秒后再问，验证不再注入。

## 五、明确不做 / 后续

- 不做自动发现全部 Nacos Skill；不做自定义标签/灰度；不按租户隔离（平台级共享，复用 PUBLIC scope）。
- 不做 Nacos `subscribeSkill` 推送订阅；不做后台定时刷新线程（TTL 懒刷新，首期清单规模 1~2 个可接受）。
- 不打开动态 Skill / SkillManage / Curator / Promotion / 写回 Nacos / 自动同步仓库源稿；不写用户 `skills/` 种子。
- 不启用 Nacos Pipeline 安全扫描（运维另议）；不做 Skill 专属危机闸。

## 六、参考

- `docs/skills-落地.md`（修订记录：允许 Nacos 只读外部 Skill 仓库）
- `docs/nacos-skill-registry-落地.md`（Skill 上传/发布与维护）
- [AgentScope 技能（Skill）文档](https://java.agentscope.io/v2/zh/docs/harness/skill)
