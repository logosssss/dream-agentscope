# DSH 会话迁移包

导出时间：2026-12-07 12:03（Asia/Shanghai）
来源会话：`session-8d14cc88-536e-4699-b3cb-0fca97a53b40`
来源工作目录：`/srv/dsh/AgentScope`
日志格式：**V4 + zstd**（`session.v4.jsonl.zstd`，1.5 MB，append-only 多帧）
SHA-256：`15bf756d12d7462c5c07cf1fe4d085749b5186354024ccfe43b83125a44583a5`

## 在目标 DSH 上导入

把整个 `dsh-session-bundle/` 传到目标机器任意位置，然后在该 DSH 的会话里执行：

```
import_chat({ format: "dsh4",
              path: "<绝对路径>/dsh-session-bundle/session-8d14cc88-536e-4699-b3cb-0fca97a53b40" })
```

或先干跑看会导入什么：

```
import_chat({ format: "dsh4", path: "<同上>", preview: true })
```

## 参数要点

| 情况 | 参数 |
|---|---|
| 目标机项目路径不同 | `cwdRemap: [{from:"/srv/dsh/AgentScope", to:"<新路径>"}]` |
| 想让它在某个已有工作区落地 | `workspaceMode: "dedicated", workspaceDir: "<目录>"` |
| 想自定义会话 id | `sessionId: "agentscope-learn"` |
| 时间戳想改成导入时刻 | `restamp: true` |

## 注意

- 本包是 **12:03 的快照**；之后新增的对话不在里面。需要最新版本就重新导出。
- 这里是 V4 日志，**必须用 `dsh4`**，不是 `dsh`（后者只认 V0–V3 的 `session[.vN].jsonl`）。
- 目标 DSH 需要启用 `dsh-chat-import` 插件（web profile 默认自带）。
- 想连**配置/插件/技能**一起搬，不要用这个包，用 `config_backup`（见导出说明）。

## 完整搬迁（可选）

在源机：

```
config_backup({ only: ["sessions", "settings", "ui", "providers", "plugins", "mcp", "skills", "agentPresets"] })
```

会得到一个 ZIP（不含 secret，除非传 `password` 加密）。传到目标机后：

```
config_import_plan({ zipPath: "<zip>" })        // 只读，出计划 + planId
config_import_apply({ planId: "<planId>", confirm: true })
```
