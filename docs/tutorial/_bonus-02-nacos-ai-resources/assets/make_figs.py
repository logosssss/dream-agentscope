# -*- coding: utf-8 -*-
"""生成加餐 02 正文配图（4 张，浅色底，与系列既有配图一致）。"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
FONT_BOLD = "C:/Windows/Fonts/msyhbd.ttc"
FONT_REG = "C:/Windows/Fonts/msyh.ttc"

BG = (255, 255, 255)
BOX = (247, 249, 252)
BOX_LINE = (214, 222, 232)
TITLE = (31, 41, 55)
SUB = (107, 114, 128)
ACCENT = (24, 95, 165)
ACCENT_BG = (232, 241, 250)
WARM = (146, 64, 14)
WARM_BG = (255, 247, 237)
LINE = (148, 163, 184)


def fb(size):
    return ImageFont.truetype(FONT_BOLD, size)


def fr(size):
    return ImageFont.truetype(FONT_REG, size)


def head(d, title, sub):
    d.text((72, 50), title, font=fb(32), fill=TITLE, anchor="la")
    d.text((72, 98), sub, font=fr(17), fill=SUB, anchor="la")


def arrow(d, p0, p1, color=LINE, width=3):
    import math
    x0, y0 = p0
    x1, y1 = p1
    d.line([p0, p1], fill=color, width=width)
    ang = math.atan2(y1 - y0, x1 - x0)
    L, W = 12, 6
    d.polygon([
        (x1, y1),
        (x1 - L * math.cos(ang) + W * math.sin(ang), y1 - L * math.sin(ang) - W * math.cos(ang)),
        (x1 - L * math.cos(ang) - W * math.sin(ang), y1 - L * math.sin(ang) + W * math.cos(ang)),
    ], fill=color)


def box(d, rect, title, lines, accent=ACCENT, bg=BOX, title_size=19, line_size=14):
    x0, y0, x1, y1 = rect
    d.rounded_rectangle([x0, y0, x1, y1], radius=10, fill=bg, outline=BOX_LINE, width=2)
    d.text((x0 + 16, y0 + 12), title, font=fb(title_size), fill=accent, anchor="la")
    yy = y0 + 42
    for line in lines:
        d.text((x0 + 16, yy), line, font=fr(line_size), fill=SUB, anchor="la")
        yy += 22


def pill(d, x0, y, text, width, color=ACCENT, bg=ACCENT_BG):
    d.rounded_rectangle([x0, y - 15, x0 + width, y + 15], radius=15, fill=bg, outline=color, width=1)
    d.text((x0 + width / 2, y), text, font=fr(14), fill=color, anchor="mm")


def three_paths():
    img = Image.new("RGB", (1440, 760), BG)
    d = ImageDraw.Draw(img)
    head(d, "三条 Nacos 链路：控制面与运行时数据面",
         "配置在 Nacos 发布，生效在用户进程的下一次请求或 Agent 构建")
    rows = [
        ("Prompt", "Nacos Prompt 管理", "latest + 事件订阅",
         ["NacosPromptCache", "4 条受管 Key", "变更事件替换缓存"],
         ["PromptAppService", "默认变量渲染 + 校验", "残留 {{ }} → 代码兜底"],
         "system prompt", ["companion / RAG", "docs / eval"]),
        ("Skill", "Nacos Skill 管理", "只读外部仓库",
         ["CachedNacosSkillRepository", "names 允许清单", "60 秒 TTL 懒刷新"],
         ["只读 AgentSkillRepository", "save/delete=false", "失败保旧 / 缺失移除"],
         "Builder.skillRepository", ["companion + RAG", "echo / docs 不挂"]),
        ("MCP", "Nacos MCP 管理", "远程定义 + 端点",
         ["CachedNacosMcpServers", "names 允许清单", "60 秒 TTL 懒刷新"],
         ["NacosMcpServerMapper", "http/sse + ${ENV}", "required=false，工具加前缀"],
         "Builder.toolsConfig", ["仅 companion", "手写 servers 优先"]),
    ]
    for i, (tag, nacos, nacos_sub, cache, mapper, target, scope) in enumerate(rows):
        y = 150 + i * 188
        d.rounded_rectangle([56, y, 1384, y + 164], radius=12, fill=(252, 253, 255),
                            outline=(226, 232, 240), width=2)
        pill(d, 76, y + 40, tag, 96)
        box(d, (174, y + 18, 462, y + 142), nacos, [nacos_sub, "允许清单决定是否加载", "PUBLIC 可见范围 ≠ 自动授权"], title_size=18)
        box(d, (494, y + 18, 786, y + 142), cache[0], cache[1:], title_size=17)
        box(d, (818, y + 18, 1110, y + 142), mapper[0], mapper[1:], title_size=17, accent=WARM, bg=WARM_BG)
        box(d, (1142, y + 18, 1368, y + 142), target, scope, title_size=16, line_size=13)
        for x0, x1 in [(462, 492), (786, 816), (1110, 1140)]:
            arrow(d, (x0, y + 80), (x1, y + 80))
    d.rounded_rectangle([72, 716, 1368, 746], radius=6, fill=ACCENT_BG, outline=ACCENT, width=1)
    d.text((90, 731), "共同规则：只读、允许清单、无全量自动发现、失败不阻断对话、密钥用 ${ENV} 占位、不向仓库回写",
           font=fb(14), fill=(12, 68, 124), anchor="lm")
    return img


def mcp_cache_flow():
    img = Image.new("RGB", (1440, 840), BG)
    d = ImageDraw.Draw(img)
    head(d, "MCP 自动发现：缓存、降级与版本选择",
         "每个 MCP 独立缓存；Temporary failure ≠ 明确缺失")
    box(d, (72, 146, 690, 224), "入口：enabled + names", ["enabled=false 或 names 为空 → 清空缓存、返回空、不访问 Nacos"])
    box(d, (72, 252, 690, 362), "按 TTL 懒刷新", ["移除不在 names 的条目（立即）", "now - checkedAt >= 60s → loader.load(name)", "缓存命中且在 TTL 内 → 直接返回旧配置"])
    box(d, (72, 382, 690, 470), "loader：ai.mcp().getMcpServer(name)", ["Nacos 最新在线版本（latest）", "NOT_FOUND 与其它异常分开处理"])
    box(d, (750, 146, 1368, 260), "成功", ["Optional 有值 → 缓存新配置，checkedAt=now", "updated 配置进入结果 map"], accent=(21, 128, 61), bg=(240, 253, 244))
    box(d, (750, 286, 1368, 404), "明确不可用（返回 empty）", ["NOT_FOUND / disabled / 非 active / 无可用远程端点", "缓存覆盖为 null → 下一轮移除旧 MCP"], accent=WARM, bg=WARM_BG)
    box(d, (750, 430, 1368, 566), "暂时失败（抛异常）", ["有上次成功配置 → 保留旧配置，checkedAt=now", "没有缓存 → 跳过；下个 TTL 再试", "失败同样退避，避免每轮请求超时/刷日志"], accent=WARM, bg=WARM_BG)
    arrow(d, (380, 224), (380, 250))
    arrow(d, (380, 362), (380, 380))
    arrow(d, (690, 426), (748, 203))
    arrow(d, (690, 426), (748, 345))
    arrow(d, (690, 426), (748, 498))
    box(d, (72, 590, 1368, 790), "映射与合并：NacosMcpServerMapper → NacosMcpRepositoryProvider", [
        "端点优先级：frontendEndpoints → backendEndpoints → remoteServerConfig.frontEndpointConfigList",
        "transport：type/ protocol 含 sse → sse；含 stream/http → http；stdio / npm / docker 包型 → 跳过",
        "URL 与 headers 的 ${ENV} 交给 McpToolsConfigFactory.resolve；required=false，prefixToolNames=true",
        "mergeInto：先放手写 mcp.servers（同名优先），再放 Nacos 项；清洗 server key 冲突时追加短哈希；最后才 builder.toolsConfig",
    ], title_size=19)
    return img


def troubleshooting():
    img = Image.new("RGB", (1440, 900), BG)
    d = ImageDraw.Draw(img)
    head(d, "排障决策树：先判层级，再看报错",
         "Nacos 页面、MCP 连接日志、模型工具调用是三个不同的观测面")
    d.rounded_rectangle([560, 140, 880, 196], radius=10, fill=ACCENT, outline=ACCENT)
    d.text((720, 168), "配置完成后表现异常", font=fb(19), fill=(255, 255, 255), anchor="mm")
    cols = [
        ("Nacos「工具列表」为空", ACCENT, ACCENT_BG, [
            "读静态 toolSpec",
            "Nacos 不主动探测远端",
            "运行时自己 tools/list",
            "回填：listTools → toolSpec",
            "release → online 指向新版",
            "回读 latest / 端点 / 工具数",
        ]),
        ("连接日志报错", WARM, WARM_BG, [
            "INVALID_USER_KEY：查 Key/参数",
            "AMap 需 Web 服务 Key",
            "?key= 不是 kye",
            "Cannot deserialize：业务错误",
            "405：可选 GET SSE 告警",
            "stdio 包型：一期跳过",
        ]),
        ("工具没被调用 / 回答拒绝", (21, 128, 61), (240, 253, 244), [
            "先看 PRE_REASONING model=",
            "glm/kimi/deepseek 策略更严",
            "换 Qwen 模型、新开会话",
            "确认 MCP 工具确实已注册",
            "不绕过模型/平台安全策略",
        ]),
        ("Prompt 发布后不生效", (91, 33, 182), (245, 243, 255), [
            "回读 version/template/variables",
            "variables 空且模板有 {{ }}",
            "渲染校验会回退代码兜底",
            "用控制台保留变量发布",
            "或把占位符改为静态文本",
            "发布后核对运行时回答",
        ]),
    ]
    x_starts = [36, 392, 748, 1104]
    for (title, color, bg, lines), x in zip(cols, x_starts):
        d.rounded_rectangle([x, 280, x + 300, 840], radius=12, fill=bg, outline=color, width=2)
        d.rounded_rectangle([x, 280, x + 300, 336], radius=12, fill=color)
        d.text((x + 150, 308), title, font=fb(16), fill=(255, 255, 255), anchor="mm")
        yy = 360
        for line in lines:
            d.rounded_rectangle([x + 14, yy, x + 286, yy + 62], radius=8, fill=(255, 255, 255), outline=(230, 234, 240))
            d.text((x + 26, yy + 22), line, font=fr(12), fill=TITLE, anchor="la")
            yy += 76
        arrow(d, (x + 150, 196), (x + 150, 276))
    d.text((72, 862), "判据优先级：回读控制面定义（最新版本/变量/端点） → 运行时日志（MCP registered / 异常类） → 模型实际工具调用 → 对话模型策略。",
           font=fr(14), fill=SUB, anchor="la")
    return img


def toolspec_flow():
    img = Image.new("RGB", (1440, 760), BG)
    d = ImageDraw.Draw(img)
    head(d, "从 tools/list 到 Nacos toolSpec：回填与上线",
         "控制台展示的是静态快照；实际 Agent 工具由客户端连接后 tools/list 决定")
    steps = [
        ("1", "连接真实 MCP", "McpClientBuilder：streamableHttpTransport / sseTransport + headers；initialize() 先初始化", "Nacos 映射出的 URL/headers，含 ${ENV} 展开"),
        ("2", "取 live tools/list", "client.listTools().block() 得到 McpSchema.Tool：name / description / inputSchema", "不要从 Nacos 定义猜工具 schema"),
        ("3", "组装 McpToolSpecification", "McpTool.setName / setDescription / setInputSchema(Map)；准备新版本 version patch+1", "复制 remoteServerConfig，不丢端点与 headers"),
        ("4", "releaseMcpServer 发新版本", "新版本状态 online，但 versionDetail.is_latest=false", "直接循环会漏掉 latest 仍指向旧版本"),
        ("5", "POST /nacos/v3/admin/ai/mcp/online", "参数：namespaceId / mcpName / version；把 latest 指到带 toolSpec 的新版本", "force-publish 不接受已经 online 的版本"),
        ("6", "回读并核对", "versionDetail.is_latest=true；toolSpec.tools 数量；frontEndpointConfigList 与 backendEndpoints", "AMap 1.0.3 丢端点 → 1.0.4 补 frontEndpointConfigList"),
    ]
    for i, (no, title, detail, note) in enumerate(steps):
        y = 148 + i * 92
        d.rounded_rectangle([88, y, 1352, y + 74], radius=10, fill=BOX, outline=BOX_LINE, width=2)
        d.ellipse([108, y + 20, 142, y + 54], fill=ACCENT_BG, outline=ACCENT, width=1)
        d.text((125, y + 37), no, font=fb(17), fill=ACCENT, anchor="mm")
        d.text((164, y + 10), title, font=fb(19), fill=TITLE, anchor="la")
        d.text((164, y + 40), detail, font=fr(14), fill=SUB, anchor="la")
        d.text((880, y + 40), note, font=fr(13), fill=WARM, anchor="la")
        if i < len(steps) - 1:
            arrow(d, (720, y + 74), (720, y + 90))
    d.rounded_rectangle([88, 708, 1352, 744], radius=7, fill=ACCENT_BG, outline=ACCENT, width=1)
    d.text((106, 726), "当前回填结果：bailian-image 1.0.1/3，amap-mcp-server 1.0.4/15，weather 1.0.1/5，howtocook 1.0.0/5",
           font=fb(15), fill=(12, 68, 124), anchor="lm")
    return img


def main():
    three_paths().save(HERE / "fig-01-three-paths.png", optimize=True)
    mcp_cache_flow().save(HERE / "fig-02-mcp-cache-flow.png", optimize=True)
    troubleshooting().save(HERE / "fig-03-troubleshooting.png", optimize=True)
    toolspec_flow().save(HERE / "fig-04-toolspec-backfill.png", optimize=True)
    print("figs done")


if __name__ == "__main__":
    main()
