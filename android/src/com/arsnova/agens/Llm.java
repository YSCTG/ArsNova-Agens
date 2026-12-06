package com.arsnova.agens;

import org.json.JSONArray;

/**
 * 模型接入服务。
 *
 * 这是"非工具能力"的第一个服务包：它不提供工具，提供的是**一次补全**。
 * 关掉 `llm` 包，会话还能开、历史还能看，只是发不出消息——
 * 这就是"能力是包"该有的语义，而不是整个 app 不能用。
 *
 * 接口刻意很小：发一次补全、取消、问模型名、问上下文上限。
 * 换服务商 = 换一个实现类，Agent 一行都不用改。
 */
public interface Llm {

    /** 一次补全。Hooks 负责把增量吐给界面。 */
    DeepSeekClient.Result complete(JSONArray messages, JSONArray tools,
                                   DeepSeekClient.Hooks hooks) throws Exception;

    /** 中断当前请求。 */
    void cancel();

    /** 当前模型名。 */
    String model();

    /** 推理强度（空 = 不传）。 */
    String effort();

    void effort(String e);

    /** 这个模型的上下文上限（token）。 */
    int contextLimit();
}
