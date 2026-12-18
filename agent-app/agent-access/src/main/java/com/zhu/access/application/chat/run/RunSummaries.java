package com.zhu.access.application.chat.run;

/**
 * 运行摘要的裁剪。和会话列表标题分开：列表标题要短（40 字），运行摘要要能看清这一轮发生了什么。
 *
 * <p>库列是 {@code agent_run.input_summary/output_summary VARCHAR(256)}，这里按 200 字符裁，
 * 留出省略号与多字节字符的余量；被裁掉的尾巴用「…」标出来，避免像原来那样断在半句上还看不出是截断。</p>
 */
public final class RunSummaries {

    /** 摘要字符上限。不要再复用列表标题的 40。 */
    public static final int LIMIT = 200;

    /** 截断标记。占一个字符，所以实际输出最长 LIMIT + 1。 */
    private static final String ELLIPSIS = "…";

    private RunSummaries() {
    }

    /**
     * 压成一行再裁。空输入得到空串，换行变空格，超长才加省略号。
     * 不做 HTML 转义：这里只落库，渲染由前端负责。
     */
    public static String clip(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replace('\r', ' ').replace('\n', ' ').strip();
        if (flat.length() <= LIMIT) {
            return flat;
        }
        return flat.substring(0, LIMIT) + ELLIPSIS;
    }
}
