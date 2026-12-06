package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/**
 * 会话存储服务。
 *
 * 第二个服务包（第一个是 `llm`）。它证明的是另一类能力：
 * 不是"发请求"，而是"把历史存下来"。
 *
 * 关掉 `store` 包：对话还能进行，但这一次的内容不会落盘——
 * 关掉它不该让 app 崩，该让它降级成"临时会话"。
 */
public interface Store {

    /** 读一整段历史。 */
    JSONArray load(String sessionId);

    /** 追加一条消息。 */
    void append(String sessionId, JSONObject msg);

    /** 整段覆盖写。 */
    void saveAll(String sessionId, JSONArray all);

    /** 替换最后一条（流式回填用）。 */
    void replaceLast(String sessionId, JSONObject msg);

    /** 更新会话索引里的时间戳与标题。 */
    void touch(Session s);

    int count(String sessionId);

    String lastRole(String sessionId);

    /** 会话正文文件（导出、诊断用）。 */
    File body(String sessionId);
}
