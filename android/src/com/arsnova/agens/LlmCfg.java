package com.arsnova.agens;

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
        /** 参考单价（USD / 1M tokens）：命中缓存输入 / 未命中输入 / 输出；0 = 未知。 */
        final double hit, miss, out;
        Provider(String id, String label, String base, String model, boolean extras,
                 double hit, double miss, double out) {
            this.id = id; this.label = label; this.base = base;
            this.model = model; this.extras = extras;
            this.hit = hit; this.miss = miss; this.out = out;
        }
    }

    /** 一个可选的模型：id 是请求里发的名字，reasoning 表示它支持推理强度。 */
    static final class Model {
        final String id, label;
        final boolean reasoning;
        Model(String id, String label, boolean reasoning) {
            this.id = id; this.label = label; this.reasoning = reasoning;
        }
    }

    /** 每个服务商的模型清单。自定义服务商返回空（用输入框手填）。 */
    static java.util.List<Model> modelsFor(String providerId) {
        java.util.List<Model> out = new java.util.ArrayList<>();
        switch (providerId) {
            case "deepseek":
                out.add(new Model("deepseek-flash", "DeepSeek Flash（快）", true));
                out.add(new Model("deepseek-reasoner", "DeepSeek Reasoner（强推理）", true));
                break;
            case "openai":
                out.add(new Model("gpt-4o-mini", "GPT-4o mini", false));
                out.add(new Model("gpt-4o", "GPT-4o", false));
                out.add(new Model("o4-mini", "o4-mini", false));
                break;
            case "kimi":
                out.add(new Model("moonshot-v1-8k", "Moonshot 8K", false));
                out.add(new Model("moonshot-v1-32k", "Moonshot 32K", false));
                out.add(new Model("moonshot-v1-128k", "Moonshot 128K", false));
                break;
            case "qwen":
                out.add(new Model("qwen-plus", "Qwen Plus", false));
                out.add(new Model("qwen-max", "Qwen Max", false));
                out.add(new Model("qwen-turbo", "Qwen Turbo", false));
                break;
            case "glm":
                out.add(new Model("glm-4-flash", "GLM-4 Flash", false));
                out.add(new Model("glm-4-plus", "GLM-4 Plus", false));
                break;
            case "silicon":
                out.add(new Model("deepseek-ai/DeepSeek-V3", "DeepSeek V3", false));
                out.add(new Model("Qwen/Qwen2.5-72B-Instruct", "Qwen2.5 72B", false));
                break;
            case "ollama":
                out.add(new Model("llama3.1", "Llama 3.1", false));
                out.add(new Model("qwen2.5", "Qwen 2.5", false));
                out.add(new Model("deepseek-r1", "DeepSeek R1", false));
                break;
            default:
                break;
        }
        return out;
    }

    /** 推理强度这一栏有没有意义：只有会真的发 reasoning_effort 的服务商才显示。 */
    static boolean effortUsable(Context c) {
        return extras(c);
    }

    static final Provider[] ALL = {
            // DeepSeek 的价是公开且稳定的，直接内置
            new Provider("deepseek", "DeepSeek（官方）", "https://api.deepseek.com",
                    "deepseek-flash", true, 0.006, 0.30, 1.20),
            // 其余服务商的价格变动频繁，不内置假数字：填了才显示成本
            new Provider("openai", "OpenAI", "https://api.openai.com/v1",
                    "gpt-4o-mini", false, 0, 0, 0),
            new Provider("kimi", "月之暗面 Kimi", "https://api.moonshot.cn/v1",
                    "moonshot-v1-8k", false, 0, 0, 0),
            new Provider("qwen", "通义千问（兼容模式）",
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", false, 0, 0, 0),
            new Provider("glm", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4",
                    "glm-4-flash", false, 0, 0, 0),
            new Provider("silicon", "硅基流动", "https://api.siliconflow.cn/v1",
                    "deepseek-ai/DeepSeek-V3", false, 0, 0, 0),
            new Provider("ollama", "本地 Ollama", "http://127.0.0.1:11434/v1",
                    "llama3.1", false, 0, 0, 0),
            new Provider("custom", "自定义（OpenAI 兼容）", "", "", false, 0, 0, 0),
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

    /** 把当前服务商的单价装进客户端（未知就是全 0 → 界面显示"—"）。 */
    static void applyPrice(Context c) {
        Provider p = byId(providerId(c));
        android.content.SharedPreferences sp = Prefs.get(c);
        double hit = sp.getFloat("price_hit", (float) p.hit);
        double miss = sp.getFloat("price_miss", (float) p.miss);
        double out = sp.getFloat("price_out", (float) p.out);
        DeepSeekClient.PRICE_HIT = hit;
        DeepSeekClient.PRICE_MISS = miss;
        DeepSeekClient.PRICE_OUT = out;
    }

    /** 切到一个预设服务商：地址与模型一起换掉，密钥不动。 */
    static void use(Context c, Provider p) {
        SharedPreferences.Editor e = Prefs.get(c).edit();
        e.putString("llm_provider", p.id);
        // 换家后单价也要跟着换，否则会拿上一家的价格算钱
        e.remove("price_hit");
        e.remove("price_miss");
        e.remove("price_out");
        if (!p.base.isEmpty()) e.putString("base_url", p.base);
        if (!p.model.isEmpty()) e.putString("model", p.model);
        e.apply();
    }
}
