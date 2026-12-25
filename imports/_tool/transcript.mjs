import { readFileSync, writeFileSync } from "node:fs";

const src = process.argv[2];
const dst = process.argv[3];

const lines = readFileSync(src, "utf8").split("\n").filter((l) => l.trim());
const events = lines.map((l) => JSON.parse(l));
const head = events.find((e) => e.type === "session");
const titleEv = events.filter((e) => e.type === "session/title").pop();

const fmt = (ms) => {
  const d = new Date(ms);
  const p = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
};
const clip = (s, n) => {
  if (typeof s !== "string") s = JSON.stringify(s);
  s = s.replace(/\r/g, "");
  return s.length > n ? s.slice(0, n) + ` …(+${s.length - n} 字)` : s;
};
const textOf = (content) => {
  if (!Array.isArray(content)) return "";
  return content
    .filter((c) => c.type === "text" && typeof c.text === "string")
    .map((c) => c.text)
    .join("\n");
};

const out = [];
out.push(`# 会话记录 · session-8d14cc88`);
out.push("");
out.push(`- 标题：**${titleEv?.data?.title ?? "(无)"}**`);
out.push(`- 源会话：\`${head?.id}\``);
out.push(`- 源工作目录：\`${head?.cwd}\`（Linux）`);
out.push(`- 创建时间：${fmt(head?.createdAt)}`);
out.push(`- 事件数：${events.length}；轮次：${events.filter((e) => e.type === "turn/start").length}`);
out.push(`- 模型预设：${head?.agentPreset ?? "-"}`);
out.push("");
out.push("> 由原始 V4 会话日志（session.v4.jsonl.zstd）解码生成，仅转写用户消息、助手正文、工具调用摘要；推理过程与完整工具输出已省略。");
out.push("");

let currentTurn = 0;
let toolNameByCall = new Map();

for (const ev of events) {
  const t = ev.type;
  if (t === "turn/start") {
    currentTurn = (ev.data?.turn ?? currentTurn + 1);
    out.push("");
    out.push(`---`);
    out.push("");
    out.push(`## 第 ${currentTurn} 轮 · ${fmt(ev.time)}`);
    out.push("");
    continue;
  }
  if (t === "user/message") {
    // 只保留真正由人输入的消息（其余为技能目录/时间上下文/作业通知等注入）
    const kind = ev.data?.source?.kind;
    if (kind && kind !== "user") continue;
    let text = textOf(ev.data?.content);
    // 剥掉 DSH 注入的环境块（system-reminder / 技能目录 / 记忆页 等）与时间戳行，只留用户真正说的话
    text = text
      .replace(/<([a-zA-Z_][\w-]*)>[\s\S]*?<\/\1>/g, "")
      .replace(/^Time sampled while preparing turn.*$/gm, "")
      .replace(/^Elapsed since the preceding.*$/gm, "")
      .replace(/^Browser time zone for this request:.*$/gm, "")
      .replace(/^background job [\w-]+ \(.*$/gm, "")
      .replace(/^Elapsed since the preceding model-visible message:.*$/gm, "")
      .trim();
    if (!text) continue;
    out.push("### 🧑 用户");
    out.push("");
    out.push(clip(text, 4000));
    out.push("");
    continue;
  }
  if (t === "assistant/message") {
    const content = ev.data?.message?.content;
    const text = textOf(content);
    if (text.trim()) {
      out.push("### 🤖 助手");
      out.push("");
      out.push(clip(text, 6000));
      out.push("");
    }
    if (Array.isArray(content)) {
      for (const c of content) {
        if (c.type === "tool-call") {
          toolNameByCall.set(c.id, c.name);
          out.push(`<details><summary>🔧 工具调用：${c.name}</summary>`);
          out.push("");
          out.push("```json");
          out.push(clip(c.arguments, 800));
          out.push("```");
          out.push("</details>");
          out.push("");
        }
      }
    }
    continue;
  }
  if (t === "tool/result") {
    const d = ev.data ?? {};
    const name = toolNameByCall.get(d.callId) ?? d.name ?? "tool";
    const body = d.result ?? d.output ?? d.content ?? "";
    const str = typeof body === "string" ? body : textOf(body?.content) || JSON.stringify(body);
    if (!str) continue;
    out.push(`<details><summary>📄 工具结果：${name}</summary>`);
    out.push("");
    out.push("```text");
    out.push(clip(str, 700));
    out.push("```");
    out.push("</details>");
    out.push("");
    continue;
  }
  if (t === "deliverables/presented") {
    out.push(`> 📦 交付物：${clip(JSON.stringify(ev.data), 600)}`);
    out.push("");
  }
}

writeFileSync(dst, out.join("\n"), "utf8");
console.log("written:", dst, "chars:", out.join("\n").length);
