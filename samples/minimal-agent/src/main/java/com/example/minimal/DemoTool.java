package com.example.minimal;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

/**
 * 示例工具：只做确定性回显，不访问任何外部资源。
 *
 * <p>加一个工具在这里只是「写一个类 + registerTool 一次」；本仓库里「加一个工具要动七处」
 * 说的是工具目录、按租户/角色放行、管理端菜单这一类平台需求，不在最小用法里。
 */
public class DemoTool {

    /** 原样返回输入文本。返回 String 作为工具结果发回模型。 */
    @Tool(name = "echo", description = "原样返回输入文本。")
    public String echo(@ToolParam(name = "text", description = "要回显的文本") String text) {
        return text == null ? "" : text;
    }
}
