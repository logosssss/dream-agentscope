# -*- coding: utf-8 -*-
"""把 index.md 转成公众号可粘贴的内联样式 HTML 片段（无外部 CSS/脚本）。"""

from pathlib import Path
import html
import re

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent

CODE = ("background:#f2f3f5;padding:1px 4px;border-radius:3px;font-size:12.5px;"
        "color:#b42318;font-family:Consolas,Menlo,monospace;word-break:break-all;"
        "overflow-wrap:anywhere;white-space:normal;line-height:1.6;")
H2 = ("font-size:18px;font-weight:600;color:#1a1a1a;margin:36px 0 16px;"
      "padding-left:10px;border-left:4px solid #185FA5;line-height:1.4;")
H3 = "font-size:16px;font-weight:600;color:#0C447C;margin:26px 0 12px;line-height:1.5;"
P = "margin:0 0 18px;word-break:break-word;overflow-wrap:anywhere;"


def inline(text):
    parts = text.split("`")
    codes = []
    out = []
    for i, part in enumerate(parts):
        if i % 2 == 1:
            codes.append(f'<code style="{CODE}">{html.escape(part)}</code>')
            out.append(f"\x00{len(codes) - 1}\x00")
            continue
        s = html.escape(part, quote=False)
        out.append(s)
    s = "".join(out)
    s = re.sub(
        r"\[([^\]]+)\]\(([^)]+)\)",
        lambda m: f'<a href="{m.group(2)}" style="color:#185FA5;text-decoration:none;">{m.group(1)}</a>',
        s,
    )
    s = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", s)
    for idx, code in enumerate(codes):
        s = s.replace(f"\x00{idx}\x00", code)
    return s


def table_html(lines):
    """手机宽度下把多列表格渲染为卡片，避免 4–5 列被压扁或横向溢出。"""
    rows = [[c.strip() for c in line.strip().strip("|").split("|")] for line in lines]
    if len(rows) < 2:
        return ""
    header, body = rows[0], rows[2:]
    cards = []
    for r in body:
        # 列数不一致时按表头补齐
        r = r + [""] * (len(header) - len(r))
        parts = [
            f'<p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#0C447C;line-height:1.65;word-break:break-word;">{inline(r[0])}</p>'
        ]
        for i in range(1, len(header)):
            label = header[i].strip()
            value = r[i].strip()
            if not value:
                continue
            parts.append(
                f'<p style="margin:5px 0 0;font-size:13px;line-height:1.75;color:#333;word-break:break-word;overflow-wrap:anywhere;">'
                f'<span style="color:#5F6B7A;font-weight:600;">{inline(label)}：</span>{inline(value)}</p>'
            )
        cards.append(
            '<section style="background:#f7f9fc;border:1px solid #e2e8f0;border-radius:8px;'
            'padding:10px 12px;margin:0 0 12px;box-sizing:border-box;max-width:100%;">'
            + "".join(parts)
            + "</section>"
        )
    return (
        '<section style="margin:0 0 18px;max-width:100%;box-sizing:border-box;">'
        + "".join(cards)
        + "</section>"
    )


def convert(md):
    lines = md.splitlines()
    # 去 front matter
    if lines and lines[0].strip() == "---":
        end = next((i for i in range(1, len(lines)) if lines[i].strip() == "---"), 0)
        lines = lines[end + 1:]
    out = [
        '<section style="font-size:15px;line-height:1.8;color:#333;letter-spacing:0.4px;'
        "font-family:-apple-system,BlinkMacSystemFont,'Helvetica Neue','PingFang SC','Microsoft YaHei',sans-serif;"
        'word-break:break-word;overflow-wrap:anywhere;box-sizing:border-box;max-width:100%;">'
    ]
    out.append(
        '  <section style="background:#E6F1FB;border-radius:8px;padding:14px 16px;margin-bottom:24px;box-sizing:border-box;max-width:100%;">'
        '<p style="margin:0;font-size:13px;color:#185FA5;line-height:1.7;">'
        "AgentScope 落地实战 加餐 02｜Nacos 动态 AI 资源</p>"
        '<p style="margin:6px 0 0;font-size:13px;color:#5F5E5A;line-height:1.7;">'
        "Prompt、Skill、MCP 的运行时热更新 · 阅读约 18 分钟</p></section>"
    )
    i = 0
    while i < len(lines):
        line = lines[i]
        stripped = line.strip()
        if not stripped:
            i += 1
            continue
        if stripped.startswith("```"):
            lang = stripped[3:].strip()
            i += 1
            buf = []
            while i < len(lines) and not lines[i].strip().startswith("```"):
                buf.append(lines[i])
                i += 1
            i += 1
            code = html.escape("\n".join(buf))
            out.append(
                '  <section style="background:#f7f8fa;border:1px solid #e8e8ea;border-radius:6px;'
                'padding:12px 12px;margin:0 0 18px;box-sizing:border-box;max-width:100%;overflow:hidden;">'
                '<pre style="margin:0;font-family:Consolas,Menlo,Monaco,monospace;font-size:11px;'
                'line-height:1.7;color:#24292e;white-space:pre-wrap;word-break:break-all;'
                'overflow-wrap:anywhere;max-width:100%;box-sizing:border-box;">'
                f"{code}</pre></section>"
            )
            continue
        if stripped.startswith("## "):
            out.append(f'  <h2 style="{H2}">{inline(stripped[3:])}</h2>')
            i += 1
            continue
        if stripped.startswith("### "):
            out.append(f'  <h3 style="{H3}">{inline(stripped[4:])}</h3>')
            i += 1
            continue
        if stripped.startswith(">"):
            buf = []
            while i < len(lines) and lines[i].strip().startswith(">"):
                t = lines[i].strip()[1:].strip()
                if t:
                    buf.append(t)
                i += 1
            if buf:
                out.append(
                '  <section style="background:#F5F8FC;border-left:3px solid #185FA5;border-radius:0 6px 6px 0;'
                    'padding:12px 14px;margin:0 0 20px;box-sizing:border-box;max-width:100%;">'
                    f'<p style="margin:0;font-size:13px;color:#44546A;line-height:1.8;word-break:break-word;overflow-wrap:anywhere;">{inline(" ".join(buf))}</p></section>'
                )
            continue
        if stripped.startswith("|"):
            buf = []
            while i < len(lines) and lines[i].strip().startswith("|"):
                buf.append(lines[i])
                i += 1
            out.append("  " + table_html(buf))
            continue
        if stripped.startswith("- "):
            items = []
            while i < len(lines) and lines[i].strip().startswith("- "):
                items.append(lines[i].strip()[2:])
                i += 1
            out.append(
                '  <ul style="margin:0 0 18px;padding-left:22px;color:#333;">'
                + "".join(f'<li style="margin-bottom:6px;word-break:break-word;overflow-wrap:anywhere;">{inline(x)}</li>' for x in items)
                + "</ul>"
            )
            continue
        if re.match(r"^\d+\.\s", stripped):
            items = []
            while i < len(lines) and re.match(r"^\d+\.\s", lines[i].strip()):
                items.append(re.sub(r"^\d+\.\s+", "", lines[i].strip()))
                i += 1
            out.append(
                '  <ol style="margin:0 0 18px;padding-left:22px;color:#333;">'
                + "".join(f'<li style="margin-bottom:6px;word-break:break-word;overflow-wrap:anywhere;">{inline(x)}</li>' for x in items)
                + "</ol>"
            )
            continue
        # 普通段落：合并连续非空行
        buf = []
        while i < len(lines) and lines[i].strip() and not lines[i].strip().startswith(
            ("#", "```", ">", "|", "- ")
        ):
            buf.append(lines[i].strip())
            i += 1
        if buf:
            out.append(f'  <p style="{P}">{inline(" ".join(buf))}</p>')
        else:
            i += 1
    out.append("</section>")
    return "\n".join(out) + "\n"


def main():
    md = (ROOT / "index.md").read_text(encoding="utf-8")
    html_text = convert(md)
    (ROOT / "wechat.html").write_text(html_text, encoding="utf-8")
    print("wechat html chars:", len(html_text))


if __name__ == "__main__":
    main()
