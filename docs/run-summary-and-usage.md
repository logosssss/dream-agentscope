# 运行摘要截断与用量漏采（2026-12 修复记录）

## 一、40 字符截断：根因与修法

`agent_run.input_summary / output_summary` 是 `VARCHAR(256)`，但库里最长的只有 **40 字符**，
且全都断在半句上、没有省略号。

根因在代码不在库：`TurnRecorder.complete(...)` 复用了会话列表的标题裁剪

```java
// 修改前
SessionListService.title(inputText),   // 列表标题用：压一行 + 截 40
SessionListService.title(output),
```

而 `SessionListService.title()` 的注释本来就写着"跨包给 ChatAppService 写运行摘要用"——两个用途共用一个限额。

修改后：

| 用途 | 位置 | 上限 |
|---|---|---|
| 会话列表标题 | `SessionListService.title()` | 仍 40（列表要短） |
| 运行摘要 | 新增 `RunSummaries.clip()` | **200**，超长补「…」，换行压空格 |

改动文件：
- 新增 `agent-app/agent-access/src/main/java/com/zhu/access/application/chat/run/RunSummaries.java`
- 修改 `agent-app/agent-access/src/main/java/com/zhu/access/application/chat/run/TurnRecorder.java`
- 新增单测 `RunSummariesTest`（4 条：长文本不再被裁、超长带省略号、正好 200 不加省略号、换行与空值）

> 历史数据不重算：库里那 185 条 40 字符摘要是真的丢了原文，只能靠新写入补上。
> 想要完整正文本来就有另一套存储（`chat_message` 气泡表），摘要只用于列表展示与排障首屏。

## 二、用量漏采：两个来源，修掉一个、暴露一个

现象：`agent_run` 221 条、`token_usage` 199 条，差 22 条；页面上就显示"这一轮没有用量记录"。

| 来源 | 是否算缺陷 | 处理 |
|---|---|---|
| 这一轮根本没调模型（纯工具轮、`memory_save` 就结束） | 正常，不该有用量 | 不动 |
| 框架回复没带 `ChatUsage`（流式收尾、工具链多段调用） | 缺陷：算不清但确实花了 | 打日志暴露，见下 |
| **护栏后处理抛错**（危机话术、人设一致性） | **缺陷：用量整个丢掉** | **已修**：`SyncAgentTurn` 把 `recordUsage` 放进 `finally` |

修改后 `SyncAgentTurn.run(...)`：

```java
Msg reply = send.send(runId, signals);
try {
    String text = turns.finish(reply == null ? null : reply.getTextContent(), context);
    return new AgentResponse(runId, text);
} finally {
    turns.recordUsage(request, runId, reply, started);   // 后处理失败也记
}
```

`ModelCallUsage.record(...)` 在"回复在、用量不在"时补一行日志：

```text
model reply has no usage, run=<runId> model=<model>
```

排障时按这行日志配 `run_id` 就能定位是哪一轮、哪个模型缺用量，再决定是补采集还是找框架侧要 usage。

## 三、验证

```powershell
$env:JAVA_HOME="E:\Program Files\Java\jdk-21.0.11"
.\mvnw.cmd -pl :agent-access,:agent-runtime -am -DskipTests package
.\mvnw.cmd -pl :agent-access,:agent-runtime -am test `
  "-Dtest=RunSummariesTest,TurnRecorderTest,SyncAgentTurnTest" `
  "-Dsurefire.failIfNoSpecifiedTests=false"
```

结果：`RunSummariesTest 4`、`TurnRecorderTest 2`、`SyncAgentTurnTest 6`（新增"护栏抛错仍记账"），全绿。

## 四、上线

这两处都在**用户进程**（`agent-bootstrap` 打包了 agent-access / agent-runtime），改完要重新部署用户进程：

```powershell
.\deploy\scripts\agent-deploy.ps1 -Target user
```

管理进程与前端不受影响；数据库结构没变，不用迁移。
