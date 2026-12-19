# 菜谱 MCP（howtocook）接入 companion 落地

状态：本地 Windows 已跑通，现网 Linux 待部署（2026-12-19）

## 一、已确认的决策（/grill-me）

| 项 | 结论 |
|---|---|
| 为什么选它 | 搭子定位是“生活陪伴、不是工具助手”；生活服务主线先补“今天吃什么/菜谱”，和已有天气、高德地图、图像生成互补 |
| MCP | `howtocook-mcp@0.2.2`（开源 HowToCook，322 道菜谱；工具：`mcp_howtocook_whatToEat` / `recommendMeals` / `getRecipesByCategory` / `getRecipeById` / `getAllRecipes`） |
| 形态 | 自托管 HTTP 常驻（Streamable HTTP，端点 `/mcp`，固定端口 **18080**），走 Nacos MCP 自动发现；不用 stdio |
| 运行位置 | 本地 Windows 与现网 Linux 各自常驻；Nacos 里只登记一份 `127.0.0.1:18080`。**本次只落地本地 Windows**；现网待部署（不擅自改现网） |
| 安全边界 | 服务无鉴权、上游默认监听所有网卡 → 用 `loopback-preload.cjs` 强制只绑 `127.0.0.1`；systemd 再加 `IPAddressDeny=any`/`IPAddressAllow=localhost` 兜底；不暴露公网、不加代理鉴权 |
| 接入范围 | 仅 companion；RAG / echo / docs 不挂；不改 RAG 工具面 |
| 工具开放 | 全部 5 个工具开放；运行时经 Nacos 映射后实际工具名为 `howtocook__mcp_howtocook_*`（Nacos 来源默认 `prefixToolNames=true`，`required=false` 软失败） |
| 提示词 | 在 Nacos `prompt.companion.system` 追加轻量规则：聊到吃什么/菜谱/做法/食材搭配时优先调用菜谱工具，不凭空编造菜谱步骤；不要一次拉全部菜谱；失败直接说明，不假装成功 |
| 个性化 | 复用现有 `memory_save` / `memory_search`：用户明确说忌口、过敏、口味偏好、减脂/素食等时保存；推荐前不确定先问或查记忆；绝不推荐已知过敏食材；属于生活建议，不替代医生/营养师 |
| 失败 | 菜谱服务挂掉或未部署时 MCP 连接失败只 WARN 并跳过该 MCP，搭子照常聊天 |

## 二、本地 Windows 运行

脚本目录：`deploy/howtocook/`

- `loopback-preload.cjs`：Node preload，把 `net.Server.listen(port, cb)` 强制补上 `127.0.0.1`（不改 npm 包源码）。
- `start-local.ps1`：若 `%LOCALAPPDATA%\dream-agentscope\howtocook\node_modules\howtocook-mcp` 不存在则 `npm install howtocook-mcp@0.2.2`，然后用 Node `--require loopback-preload.cjs build/index.js --transport http --port 18080` 隐藏启动；日志在 `%LOCALAPPDATA%\dream-agentscope\howtocook\logs\`，PID 在 `howtocook.pid`；启动后轮询 `/health`。
- `stop-local.ps1`：按 PID/端口停止 Node 进程。

本机 PowerShell 执行策略默认禁止未签名 `.ps1`，运行方式：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File E:\dream-agentscope\deploy\howtocook\start-local.ps1
```

已验证：

- 监听 `127.0.0.1:18080`（不是 `0.0.0.0` / `::`），Node 进程 PID 写入 pid 文件；
- `GET http://127.0.0.1:18080/health` → `{"status":"ok","transport":"http"}`；
- `GET http://127.0.0.1:18080/info` → `version 0.2.2`, `recipeCount 322`, endpoints 包含 `mcp:/mcp`。

## 三、Nacos 配置（已生效）

### 1. MCP 管理

已创建并上线 `howtocook` v1.0.0（`dream-agentScope`）：

- protocol / frontProtocol：`mcp-streamable`；enabled=true、status=active、latest=true；
- `remoteServerConfig.exportPath=/mcp`；
- `frontEndpointConfigList`：`type=streamable-http`、`protocol=http`、`endpointType=BACKEND`、`endpointData=127.0.0.1:18080`、`path=/mcp`；
- `toolSpec.tools` 已回填 5 个真实工具（含 name/description/inputSchema），Nacos 页面工具列表可见。

### 2. 业务配置 `agent-bootstrap.yaml`

`mcp.nacos.names` 已追加 `howtocook`（保留 weather / amap / bailian-image）：

```yaml
agentscope:
  runtime:
    mcp:
      nacos:
        enabled: true
        names:
          - ai.sidetrip.connect/weather
          - amap-mcp-server
          - bailian-image
          - howtocook
        cache-ttl-seconds: 60
```

> 注意：业务配置本地与现网共用，现网一旦运行支持 Nacos MCP 自动发现的新代码，会尝试连接 `127.0.0.1:18080`；如果现网没有部署 howtocook 服务，该 MCP 会软失败打 WARN（不影响其他对话）。所以在现网正式启用前，先按下一节部署 Linux 常驻服务。

## 四、现网 Linux 部署步骤（待执行，本次未操作现网）

1. 在服务器安装 Node.js（建议 20+）与 npm，例如 `apt-get install -y nodejs npm`（按现网系统实际包管理器）。
2. 把 howtocook-mcp 安装到 `/opt/dream-agentscope/howtocook`：

   ```bash
   mkdir -p /opt/dream-agentscope/howtocook
   cd /opt/dream-agentscope/howtocook
   npm install --no-audit --no-fund howtocook-mcp@0.2.2
   ```

3. 把 `deploy/howtocook/loopback-preload.cjs` 放到 `/opt/dream-agentscope/deploy/howtocook/loopback-preload.cjs`；
4. 用 `deploy/howtocook/howtocook-mcp.service` 作为 systemd unit（按需调整 `User`/`Group`/Node 路径），然后：

   ```bash
   systemctl daemon-reload
   systemctl enable --now howtocook-mcp
   systemctl status howtocook-mcp
   curl -s http://127.0.0.1:18080/health
   ss -ltnp | grep 18080   # 应只有 127.0.0.1:18080
   ```

`howtocook-mcp.service` 同时设置 `IPAddressDeny=any` / `IPAddressAllow=localhost`，作为 preload 之外的兜底。

## 五、Prompt 更新（已生效）

Nacos `prompt.companion.system` latest 已到 **`1.0.2`**，在原文档查询规范后追加：

```text
## 菜谱与饮食建议（howtocook 菜谱 MCP）
- 当用户聊到“今天吃什么”、菜谱推荐、某道菜的做法或食材、按菜系/分类选菜、一周饮食安排时，
  优先调用 howtocook 菜谱 MCP 的工具（今天吃什么、推荐餐食、按分类查菜谱、按 ID 查菜谱详情等），
  不要凭空编造菜谱的配料和步骤。不要一次拉取全部菜谱列表；工具不可用或调用失败时，直接说明并只给一般性建议。
- 用户明确提到忌口、过敏、口味偏好或饮食目标（如不吃辣、对花生过敏、减脂、素食）时，
  使用 memory_save 记入该用户的长期记忆；给出菜谱或推荐前若不确定，先问一句，或使用 memory_search 查询已有偏好。
  绝不推荐用户已知过敏的食材。
- 菜谱与饮食建议属于生活建议，不替代医生或营养师的专业意见。
```

说明：Nacos 3.3 的 `POST /nacos/v3/admin/ai/prompt` 发布新版本时不保留 Prompt 变量列表；原模板中的 `{{query}}` 等变量默认值本来都是空串，本次发布 `1.0.2` 时把占位符改成 `<query>`/`<doc_id>`/`<user_input>`/`<summary>` 静态写法（不再含 `{{`/`}}`），行为等价且避免运行时因变量缺失回退兜底。原文档查询规则与 howtocook 规则均保留。

## 六、验证记录

- 本地服务：127.0.0.1:18080，health OK，322 道菜谱；
- Nacos MCP：`howtocook` v1.0.0，latest=true，`toolSpec` 5 个工具；
- 运行时 Nacos 发现冒烟（临时测试已删除）：`NacosMcpRepositoryProvider` 映射得到 `transport=http`、`url=http://127.0.0.1:18080/mcp`；构建 HarnessAgent 后注册工具：
  - `howtocook__mcp_howtocook_getAllRecipes`
  - `howtocook__mcp_howtocook_getRecipeById`
  - `howtocook__mcp_howtocook_getRecipesByCategory`
  - `howtocook__mcp_howtocook_recommendMeals`
  - `howtocook__mcp_howtocook_whatToEat`
- Nacos 业务配置 allowlist 已包含 `howtocook`；
- Prompt latest 1.0.2 已含 howtocook 规则且无残留 `{{`/`}}`；变量列表为空。

## 七、本地试用

确认本地 howtocook 服务在跑（`start-local.ps1`），然后在 `/companion` 新开会话问：

> 今天吃什么？推荐一道不辣的晚餐。

或：

> 我最近在减脂，晚上想吃点高蛋白的，有什么推荐？

预期模型调用 `howtocook__mcp_howtocook_whatToEat` / `howtocook__mcp_howtocook_recommendMeals` 等工具并给出菜谱；若 Nacos 热更未及时或进程未加载新提交，请重启本地 `BootstrapApplication`。
