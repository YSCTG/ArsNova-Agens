package com.arsnova.agens;

/**
 * agent 循环的策略。
 *
 * 循环本体还在 Agent（它和会话、工具、流式回调纠缠在一起，硬拆只会把 1600 行分到两个文件）。
 * 但**策略**是可以换的：跑几轮、断流重试几次——这些是"循环包"的职责。
 *
 * 拆到这里的好处是具体的：想收紧轮数或加大重试，改的是包的配置，
 * 而不是去 Agent 里找那个魔法数字。
 */
public interface Loop {

    /** 一轮对话里最多执行几次工具调用。 */
    int maxTurns();

    /** 连接中断时最多续写几次。 */
    int streamRetries();
}
