# -*- coding: utf-8 -*-
"""生成加餐 02 的三张封面（程序化深色科技底图 + 文字叠加）。"""

from pathlib import Path
import math
import random

from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
FONT_BOLD = "C:/Windows/Fonts/msyhbd.ttc"
FONT_REG = "C:/Windows/Fonts/msyh.ttc"

SERIES = "AgentScope 落地实战 加餐 02"
TITLE_CN = "Nacos 动态 AI 资源"
TITLE_SUB = "Prompt · Skill · MCP 热更新"
TECH = "允许清单 · 60s TTL · 失败保旧 · 版本回填"
META = "Java 21 · AgentScope 2.0.5 · Nacos 3.3"
SITE = "dream-saas.com"

CYAN = (56, 189, 248)
WHITE = (245, 249, 255)
DIM = (160, 185, 215)
FAINT = (112, 140, 174)


def font(path, size):
    return ImageFont.truetype(path, size)


def make_bg(w, h, seed=7):
    rnd = random.Random(seed)
    img = Image.new("RGB", (w, h), (6, 12, 26))
    px = img.load()
    for y in range(h):
        for x in range(w):
            # 深蓝渐变 + 右上方青色光晕
            t = (x / max(1, w - 1)) * 0.6 + (y / max(1, h - 1)) * 0.4
            glow = math.exp(-(((x - w * 0.78) / (w * 0.42)) ** 2 + ((y - h * 0.22) / (h * 0.55)) ** 2))
            r = int(5 + 10 * t + 8 * glow)
            g = int(12 + 24 * t + 64 * glow)
            b = int(28 + 42 * t + 96 * glow)
            px[x, y] = (min(255, r), min(255, g), min(255, b))
    # 细网格
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ld = ImageDraw.Draw(layer)
    step = max(44, w // 28)
    for x in range(0, w, step):
        ld.line([(x, 0), (x, h)], fill=(90, 150, 210, 22), width=1)
    for y in range(0, h, step):
        ld.line([(0, y), (w, y)], fill=(90, 150, 210, 22), width=1)
    # 节点与连线（右半区，模拟三类资源的拓扑）
    nodes = []
    for _ in range(18):
        nx = rnd.randint(int(w * 0.48), w - 20)
        ny = rnd.randint(20, h - 20)
        nodes.append((nx, ny))
    for i, (x, y) in enumerate(nodes):
        for j in range(i + 1, min(len(nodes), i + 4)):
            x2, y2 = nodes[j]
            if abs(x2 - x) + abs(y2 - y) < w * 0.32:
                ld.line([(x, y), (x2, y2)], fill=(56, 189, 248, 44), width=1)
    for x, y in nodes:
        r = rnd.choice([3, 4, 5, 7])
        ld.ellipse([x - r, y - r, x + r, y + r], fill=(110, 210, 250, 150))
    img = Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB")
    # 左侧压暗保证文字对比度
    scrim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    sp = scrim.load()
    for x in range(w):
        a = int(210 * max(0.0, 1 - x / (w * 0.72)))
        for y in range(h):
            sp[x, y] = (4, 9, 18, a)
    img = Image.alpha_composite(img.convert("RGBA"), scrim)
    return img


def draw_wide(img):
    d = ImageDraw.Draw(img)
    w, h = img.size
    x = 56
    chip_f = font(FONT_REG, 18)
    tw = d.textlength(SERIES, font=chip_f)
    d.rounded_rectangle([x, 44, x + tw + 28, 82], radius=19, fill=(30, 58, 92), outline=(56, 120, 180))
    d.text((x + 14, 63), SERIES, font=chip_f, fill=(176, 212, 242), anchor="lm")
    d.rectangle([x, 106, x + 46, 111], fill=CYAN)
    d.text((x, 130), TITLE_CN, font=font(FONT_BOLD, 43), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 188), TITLE_SUB, font=font(FONT_BOLD, 33), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 256), TECH, font=font(FONT_REG, 17), fill=DIM, anchor="la")
    d.text((x, 292), META, font=font(FONT_REG, 15), fill=FAINT, anchor="la")
    d.text((x, 332), SITE, font=font(FONT_REG, 14), fill=(112, 142, 178), anchor="la")
    return img


def draw_square(img):
    d = ImageDraw.Draw(img)
    w, h = img.size
    x = 40
    d.text((x, 270), SERIES, font=font(FONT_REG, 14), fill=(160, 190, 226), anchor="la")
    d.rectangle([x, 300, x + 34, 304], fill=CYAN)
    d.text((x, 318), "Nacos 动态", font=font(FONT_BOLD, 38), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 368), "AI 资源热更新", font=font(FONT_BOLD, 34), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 428), "Prompt · Skill · MCP", font=font(FONT_REG, 15), fill=DIM, anchor="la")
    d.text((x, 454), "AgentScope 2.0.5 · Nacos 3.3", font=font(FONT_REG, 13), fill=(100, 128, 165), anchor="la")
    return img


def draw_csdn(img):
    d = ImageDraw.Draw(img)
    w, h = img.size
    x = 88
    chip_f = font(FONT_REG, 22)
    tw = d.textlength(SERIES, font=chip_f)
    d.rounded_rectangle([x, 78, x + tw + 34, 124], radius=23, fill=(30, 58, 92), outline=(56, 120, 180))
    d.text((x + 17, 101), SERIES, font=chip_f, fill=(176, 212, 242), anchor="lm")
    d.rectangle([x, 168, x + 60, 173], fill=CYAN)
    d.text((x, 198), "Nacos 动态 AI 资源", font=font(FONT_BOLD, 64), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 286), "Prompt · Skill · MCP 热更新", font=font(FONT_BOLD, 48), fill=WHITE, anchor="la", stroke_width=2, stroke_fill=(5, 11, 22))
    d.text((x, 396), TECH, font=font(FONT_REG, 24), fill=DIM, anchor="la")
    d.text((x, 444), META, font=font(FONT_REG, 21), fill=FAINT, anchor="la")
    d.rectangle([x, 604, x + 300, 605], fill=(70, 100, 136))
    d.text((x, 622), SITE, font=font(FONT_REG, 20), fill=(112, 142, 178), anchor="la")
    return img


def main():
    draw_wide(make_bg(900, 383)).save(HERE / "cover-900x383.png", optimize=True)
    draw_square(make_bg(500, 500, seed=11)).save(HERE / "cover-500x500.png", optimize=True)
    draw_csdn(make_bg(1280, 720, seed=5)).save(HERE / "cover-csdn-1280x720.png", optimize=True)
    print("covers done")


if __name__ == "__main__":
    main()
