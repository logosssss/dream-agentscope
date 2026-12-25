# -*- coding: utf-8 -*-
"""生成 CSDN 专用稿：
1) 保留 index.md 母版全部小节与 assets/csdn-extra.md.tpl 的四节补充；
2) 去掉正文/表格里的行内 code 反引号（CSDN 默认渲染为下划线，密集时很乱；fenced 代码块保留语法高亮）；
3) 图片改为 jsDelivr 外链（CSDN 不识别本地 assets/ 相对路径）。
"""

from pathlib import Path
import re

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
BASE_URL = "https://cdn.jsdelivr.net/gh/logosssss/dream-agentscope@main/docs/tutorial/_bonus-02-nacos-ai-resources/"

INTRO = (
    "> **CSDN 版说明。** 本文是《AgentScope 落地实战》加餐 02 的 CSDN 专用排版："
    "保留公众号版全部小节与事实，并按 CSDN 阅读习惯改为短段、子标题、列表与结论框；"
    "另加「CSDN 补充一～四」四节，包含缓存/映射代码走读、"
    "toolSpec 回填与版本操作、百炼模型 provider 分层、验证矩阵与部署边界。\n\n"
)


def escape_inline_code(match):
    """把行内 code 变成普通文本，并做最小 Markdown/HTML 转义。"""
    s = match.group(1)
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    for ch in ("\\", "*", "_", "[", "]", "`", "|"):
        s = s.replace(ch, "\\" + ch)
    return s


def transform_outside_fences(text):
    lines = text.splitlines(keepends=True)
    out = []
    in_fence = False
    for line in lines:
        stripped = line.lstrip()
        if stripped.startswith("```"):
            in_fence = not in_fence
            out.append(line)
            continue
        if in_fence:
            out.append(line)
            continue
        # 图片：改为 jsDelivr 外链，并在下方补一行图注
        def image_repl(m):
            alt, rel = m.group(1), m.group(2)
            url = BASE_URL + rel if not rel.startswith("http") else rel
            return f"![{alt}]({url})\n\n*{alt}*"
        line = re.sub(r"!\[([^\]]+)\]\((assets/[^)]+)\)", image_repl, line)
        line = re.sub(r"`([^`\n]+)`", escape_inline_code, line)
        out.append(line)
    return "".join(out)


def main():
    body = (HERE / "csdn-body.md.tpl").read_text(encoding="utf-8")
    extra = (HERE / "csdn-extra.md.tpl").read_text(encoding="utf-8")
    doc = INTRO + body + "\n" + extra
    doc = transform_outside_fences(doc)
    comment = (
        "<!-- CSDN 排版：行内标识改为纯文本，避免 CSDN 默认 code 下划线；"
        "图片为 jsDelivr 外链，需先把本目录推送到 GitHub。"
        "若发布前外链不可用，可在 CSDN 编辑器上传 assets 下 4 张 fig-*.png 替换。 -->\n\n"
    )
    (ROOT / "csdn.md").write_text(comment + doc, encoding="utf-8")
    print("csdn chars:", len(doc), "cjk:", len(re.findall(r"[\u4e00-\u9fa5]", doc)))


if __name__ == "__main__":
    main()
