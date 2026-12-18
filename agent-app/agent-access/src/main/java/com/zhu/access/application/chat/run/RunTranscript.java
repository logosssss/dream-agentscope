package com.zhu.access.application.chat.run;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 一轮对话已经产出的正文：增量一路攒着，结束帧到了就整段替换。
 *
 * <p>为什么要攒：运行摘要原来只认 {@code agent_result}，可用户关页面（取消）或中途报错时根本等不到
 * 结束帧，摘要就落成空串——偏偏这是最需要看「已经生成了多少」的场合。这里留一份兜底草稿。
 *
 * <p>上限是硬截断：模型可以推几万字，摘要列只有 256，没必要把整篇留在内存里。
 */
public final class RunTranscript {

    /** 兜底草稿最多留这么多字符。够摘要取首屏，也不至于跟着长输出吃内存。 */
    public static final int MAX_CHARS = 8000;

    /** 结束帧的全文。还没收到时为 null，用于区分「替换过」与「只有草稿」。 */
    private final AtomicReference<String> finalText = new AtomicReference<>();

    private final StringBuilder draft = new StringBuilder();

    /** 追加一段增量。已经收到结束帧、或草稿满了就直接丢。 */
    public synchronized void appendDelta(String delta) {
        if (delta == null || delta.isEmpty() || finalText.get() != null) {
            return;
        }
        int room = MAX_CHARS - draft.length();
        if (room <= 0) {
            return;
        }
        draft.append(delta, 0, Math.min(delta.length(), room));
    }

    /** 结束帧到了：整段替换，后续增量不再收。 */
    public synchronized void replace(String text) {
        finalText.set(text == null ? "" : text);
    }

    /** 当前最可信的正文：有结束帧用结束帧，否则用草稿。 */
    public synchronized String text() {
        String full = finalText.get();
        return full != null ? full : draft.toString();
    }
}
