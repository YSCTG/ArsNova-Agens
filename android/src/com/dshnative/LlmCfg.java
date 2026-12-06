package com.dshnative;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 模型服务商：地址、模型名、以及"要不要发 DeepSeek 专有字段"。
 *
 * 为什么需要最后一个开关：本客户端说 OpenAI 的 /chat/completions 协议，
 * 但会额外塞 `thinking` / `reasoning_effort`。DeepSeek 认这两个字段，
 * 别的服务商有的直接 400，所以按服务商决定发不发。
 *
 * 密钥只有一个（和以前一样），换服务商时自己换 key。
 */
final class LlmCfg {

    static final class Provider {
        final String id, label, base, model;
        final boolean extras;
        Provider(String id, String label, String base, String model, boolean extras) {
            this.id = id; this.label = label; this.base = base;
            this.model = model; this.extras = extras;
        }
    }

    static final Provider[] ALL = {
            new Provider("deepseek", "DeepSeek（官方）", "https://api.deepseek.com",
                    "deepseek-flash", true),
            new Provider("openai", "OpenAI", "https://api.openai.com/v1",
                    "gpt-4o-mini", false),
            new Provider("kimi", "月之暗面 Kimi", "https://api.moonshot.cn/v1",
                    "moonshot-v1-8k", false),
            new Provider("qwen", "通义千问（兼容模式）",
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", false),
            new Provider("glm", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4",
                    "glm-4-flash", false),
            new Provider("silicon", "硅基流动", "https://api.siliconflow.cn/v1",
                    "deepseek-ai/DeepSeek-V3", false),
            new Provider("ollama", "本地 Ollama", "http://127.0.0.1:11434/v1",
                    "llama3.1", false),
            new Provider("custom", "自定义（OpenAI 兼容）", "", "", false),
    };

    private LlmCfg() {}

    static Provider byId(String id) {
        for (Provider p : ALL) if (p.id.equals(id)) return p;
        return ALL[0];
    }

    static String providerId(Context c) {
        return Prefs.get(c).getString("llm_provider", "deepseek");
    }

    static String baseUrl(Context c) {
        return Prefs.get(c).getString("base_url", DeepSeekClient.BASE);
    }

    static String model(Context c) {
        return Prefs.get(c).getString("model", "deepseek-flash");
    }

    /** 发不发 DeepSeek 专有字段。自定义服务商按"不发"处理，兼容性优先。 */
    static boolean extras(Context c) {
        return byId(providerId(c)).extras;
    }

    /** 切到一个预设服务商：地址与模型一起换掉，密钥不动。 */
    static void use(Context c, Provider p) {
        SharedPreferences.Editor e = Prefs.get(c).edit();
        e.putString("llm_provider", p.id);
        if (!p.base.isEmpty()) e.putString("base_url", p.base);
        if (!p.model.isEmpty()) e.putString("model", p.model);
        e.apply();
    }
}
