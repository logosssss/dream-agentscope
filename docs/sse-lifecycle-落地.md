# SSE 流式收口：事件名、错误回执与取消兜底

状态：**已完成**

> 背景：`docs/tutorial/04-sse-stream-lifecycle/index.md` 讲清了「增量追加 / 终态替换 / 三档审核」，
> 它的第 09 节列了六条可改项。本文记录其中真正落地的几条、一条被否掉的，以及核对时发现的另外三个缺陷。

## 一、落地了什么

| 改动 | 位置 | 之前的表现 |
|---|---|---|
| 工具与审批步骤的状态写成 `STARTED` | `RunStep.STARTED`、`StreamRunSteps.addNamed` | 写的是 `SUCCEEDED`。流里只推了「开始」，没有成功回执，管理端「运行回查」却显示工具成功 |
| 取消/报错时运行摘要用已生成的草稿兜底 | 新增 `RunTranscript`（上限 8000 字） | 摘要只认 `agent_result`；用户关页面那一轮拿不到结束帧，摘要落成空串 |
| 出错回一条 `error` 事件 | `ChatTurn.stream` 的 `onErrorResume` | 只在服务端记错误码，前端只看到流结束——分不清「生成中断」和「网络抖动」 |
| 对外事件名脱离框架枚举 | `AgentStreamEvent` 常量 + `AgentStreamEvents.typeOf` | 直接 `getType().name().toLowerCase()`，框架改名后语义静默消失（前端靠 `endsWith` 猜） |
| 危机档补 `generating` 事件 | `CrisisReplyOutlet.holdThenFinish` | 扣住增量期间一帧都不发，界面像卡死；这条事件兼作心跳 |
| 取消补一行日志 | `ChatTurn.logCancelled` | 只有运行状态和指标计数，没有带 `runId` 的日志行，排障分不清取消与失败 |
| 步骤数上限 200 | `StreamRunSteps.MAX_STEPS` | 模型反复调工具时步骤列表无限长，要序列化进运行记录 |
| SSE 帧序号 | `ChatSse.of`（WEB 与 API 共用一个包装） | 帧没有 id，客户端无从判重、也发现不了丢帧 |
| 前端空闲看门狗 | `useStreaming` 的 `idleTimeoutMs`（默认 90s） | `reader.read()` 可以永久挂起，界面一直显示「生成中」 |

状态纠正很关键：`onErrorResume` 把错误转成正常终止后，`doFinally` 收到的信号是 `ON_COMPLETE`，
不纠就会把失败记成成功。现在按「有错误码即 `FAILED`」覆盖。

## 二、被否掉的一条

**把收口挪到弹性线程池**。看起来能省下调度线程，但代价是「流结束」与「运行记录已落库」脱钩：
前端刚收到结束就去查运行会查不到，`ChatRunTest` 这类「`blockLast()` 后立刻断言」的用例也会变成竞态。
落库仍在收口线程上同步做，这条留在原地。

## 三、核对时发现的两处额外问题

- `ChatRunTest.successStoresRunIdAndShortSummary` 一直断言摘要 40 字，而摘要上限早就改成 200
  （`RunSummaries.LIMIT`），这条用例在改摘要那次就已经红了。已按 200 口径修正。
- `ChatRunTest.streamErrorStoresType` 依赖「流报错向上抛」，改成回 `error` 事件后语义变了，用例同步改。

## 四、还没做

- **断点续传**：帧序号已经有了（`id:` 从 1 递增，前端按它判重并在跳号时提示），但真正的续传还要服务端
  按 runId 留一段重放缓冲并接受 `Last-Event-ID` 回放，这部分没做。协议已经对齐，实现时不用再动前端。
- **名额跟着订阅走**：`GatedChat.stream` 在返回 Flux 前就占名额，未订阅会泄漏；但 `ConcurrentRunGuard`
  的名额键带 TTL（单次超时 + 30s），会自愈，严重度低于文章描述。**这一条决定不做**：把 `enter` 挪进
  `Flux.defer` 会让额度拒绝从「同步抛出 → 200 + ok=false」变成流里的错误信号，前端就拿不到可读的
  拒绝原因了，代价大于收益。

## 五、验证

```powershell
.\mvnw.cmd -o "-Dtest=ChatTurnTest,StreamRunStepsTest,RunTranscriptTest,AgentStreamEventsTest,ChatSseTest,ChatRunTest,GatedChatTest" `
  "-Dsurefire.failIfNoSpecifiedTests=false" test
```

新增/更新用例：`ChatTurnTest`（5）、`StreamRunStepsTest`（4）、`RunTranscriptTest`（4）、
`AgentStreamEventsTest`（3）、`ChatSseTest`（3）、`ChatRunTest`（7）、`CrisisReplyOutletTest`（5）。
