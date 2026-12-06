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
public final class LlmCfg {

    /**
     * 推理强度的唯一来源。
     * 以前三处各写各的默认值：小标签用 max、对话框和 Agent 用 high ——
     * 从没手动设过时，标签显示 Max 而实际按 High 跑（用户看到的就是这个）。
     */
    public static String effort(android.content.Context c) {
        return Prefs.get(c).getString("reasoning_effort", "high");
    }

    /** 首次把默认值落盘：界面显示的和实际用的是同一个值，不再靠各处兜底。 */
    public static void ensureEffort(android.content.Context c) {
        if (!Prefs.get(c).contains("reasoning_effort")) {
            Prefs.get(c).edit().putString("reasoning_effort", "high").apply();
        }
    }


    public static final class Provider {
        public final String id, label, base, model;
        public final boolean extras;
        /** 参考单价（USD / 1M tokens）：命中缓存输入 / 未命中输入 / 输出；0 = 未知。 */
        public final double hit, miss, out;
        Provider(String id, String label, String base, String model, boolean extras,
                 double hit, double miss, double out) {
            this.id = id; this.label = label; this.base = base;
            this.model = model; this.extras = extras;
            this.hit = hit; this.miss = miss; this.out = out;
        }
    }

    /** 一个可选的模型：id 是请求里发的名字，reasoning 表示它支持推理强度。 */
    public static final class Model {
        public final String id, label;
        /** 这个模型支持的推理档（空数组 = 不支持）。 */
        public final String[] efforts;
        /** 用哪个请求字段发：reasoning_effort / thinking / null（不发）。 */
        public final String field;
        Model(String id, String label, String[] efforts, String field) {
            this.id = id; this.label = label;
            this.efforts = efforts; this.field = field;
        }
        boolean hasEffort() { return efforts != null && efforts.length > 0 && field != null; }
    }

    public static final String[] EFFORT_FULL = {"none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra"};
    public static final String[] EFFORT_3 = {"low", "medium", "high"};
    public static final String[] EFFORT_2 = {"low", "high"};
    public static final String[] EFFORT_NONE = {};

    /** 每个服务商的模型清单。自定义服务商返回空（用输入框手填）。 */
    public static java.util.List<Model> modelsFor(String providerId) {
        java.util.List<Model> out = new java.util.ArrayList<>();
        switch (providerId) {
            case "deepseek":
                out.add(new Model("deepseek-flash", "DeepSeek Flash（快）", EFFORT_FULL, "reasoning_effort"));
                out.add(new Model("deepseek-reasoner", "DeepSeek Reasoner（强推理）", EFFORT_FULL, "reasoning_effort"));
                break;
            case "openai":
                out.add(new Model("gpt-4o-mini", "GPT-4o mini", EFFORT_NONE, null));
                out.add(new Model("gpt-4o", "GPT-4o", EFFORT_NONE, null));
                out.add(new Model("o4-mini", "o4-mini（推理）", EFFORT_3, "reasoning_effort"));
                break;
            case "minimax":
                out.add(new Model("MiniMax-M4", "MiniMax M4", EFFORT_3, "reasoning_effort"));
                out.add(new Model("MiniMax-M2", "MiniMax M2", EFFORT_3, "reasoning_effort"));
                out.add(new Model("abab6.5s-chat", "abab6.5s", EFFORT_NONE, null));
                break;
            case "kimi":
                out.add(new Model("kimi-k2-turbo-preview", "Kimi K2 Turbo", EFFORT_2, "reasoning_effort"));
                out.add(new Model("moonshot-v1-128k", "Moonshot 128K", EFFORT_NONE, null));
                out.add(new Model("moonshot-v1-32k", "Moonshot 32K", EFFORT_NONE, null));
                break;
            case "qwen":
                out.add(new Model("qwen3-max", "Qwen3 Max", EFFORT_2, "reasoning_effort"));
                out.add(new Model("qwen-plus", "Qwen Plus", EFFORT_NONE, null));
                out.add(new Model("qwen-turbo", "Qwen Turbo", EFFORT_NONE, null));
                break;
            case "glm":
                out.add(new Model("glm-4.6", "GLM-4.6", EFFORT_3, "reasoning_effort"));
                out.add(new Model("glm-4-flash", "GLM-4 Flash", EFFORT_NONE, null));
                break;
            case "silicon":
                out.add(new Model("deepseek-ai/DeepSeek-V3", "DeepSeek V3", EFFORT_NONE, null));
                out.add(new Model("Qwen/Qwen3-235B-A22B", "Qwen3 235B", EFFORT_2, "reasoning_effort"));
                break;
            case "ollama":
                out.add(new Model("deepseek-r1", "DeepSeek R1", EFFORT_NONE, null));
                out.add(new Model("qwen3", "Qwen 3", EFFORT_2, "reasoning_effort"));
                out.add(new Model("llama3.1", "Llama 3.1", EFFORT_NONE, null));
                break;
            default:
                break;
        }
        return out;
    }

    /**
     * 把界面的八档映射成"这家真的认的值"。
     * 依据（2026-12 查文档）：
     *   DeepSeek   reasoning_effort: minimal/low/medium/high/xhigh/max/ultra，off → thinking.disabled
     *   OpenAI     reasoning_effort: minimal/low/medium/high（o 系只有 low/medium/high）
     *   MiniMax    reasoning_effort: low/medium/high/xhigh/max（没有 none；M4 不能关思考，关会 400）
     *   GLM        thinking.type enabled/disabled；reasoning_effort 仅 5.2+：max/high/low（5.4/5.3）
     *   其他（Kimi/Qwen/硅基/Ollama/自定义）按 OpenAI 兼容保守值 low/medium/high
     *
     * @return 要发送的值；null = 这个档位对这家没有对应值（不发）
     */
    public static String mapEffort(String providerId, String level) {
        if (level == null || level.isEmpty()) return null;
        boolean off = "none".equals(level) || "off".equals(level);
        switch (providerId) {
            case "deepseek":
                return off ? null : level;               // off 走 thinking.disabled
            case "openai":
                if (off) return null;
                if ("minimal".equals(level)) return "minimal";
                if ("low".equals(level)) return "low";
                if ("medium".equals(level)) return "medium";
                return "high";                            // high/xhigh/max/ultra → high
            case "minimax":
                // 没有 none，且 M4 不能关思考：off 也发 low，避免 400
                if ("minimal".equals(level) || off) return "low";
                if ("low".equals(level) || "medium".equals(level) || "high".equals(level)) return level;
                if ("xhigh".equals(level)) return "xhigh";
                return "max";                             // max/ultra → max
            case "glm":
                if (off) return null;                     // off 走 thinking.disabled
                if ("minimal".equals(level) || "low".equals(level)) return "low";
                if ("medium".equals(level) || "high".equals(level)) return "high";
                return "max";                             // xhigh/max/ultra → max
            default:
                if (off) return null;
                if ("low".equals(level) || "medium".equals(level) || "high".equals(level)) return level;
                return "high";
        }
    }

    /** 这家能不能用 thinking:{type:disabled} 关掉思考。 */
    public static boolean canDisableThinking(String providerId) {
        return "deepseek".equals(providerId) || "glm".equals(providerId);
    }

    /** 当前选中的模型（找不到就返回 null）。 */
    public static Model currentModel(Context c) {
        String pid = providerId(c);
        String m = model(c);
        for (Model x : modelsFor(pid)) if (x.id.equals(m)) return x;
        return null;
    }

    /** 推理强度发到哪个字段：null = 这个模型不发。 */
    public static String effortField(Context c) {
        String pid = providerId(c);
        if ("custom".equals(pid)) return "reasoning_effort";   // 自定义：按 OpenAI 兼容约定试
        Model m = currentModel(c);
        return m == null ? null : m.field;
    }

    /** 这个模型支持哪些档位（空 = 不支持）。 */
    public static String[] efforts(Context c) {
        Model m = currentModel(c);
        if (m != null) return m.efforts;
        return "custom".equals(providerId(c)) ? EFFORT_3 : EFFORT_NONE;
    }

    /** 推理强度这一栏有没有意义：当前模型真的支持档位才显示。 */
    public static boolean effortUsable(Context c) {
        return true;   // 八档推理强度对所有服务商通用，界面不再按模型分叉
    }

    public static final Provider[] ALL = {
            // DeepSeek 的价是公开且稳定的，直接内置
            new Provider("deepseek", "DeepSeek（官方）", "https://api.deepseek.com",
                    "deepseek-flash", true, 0.006, 0.30, 1.20),
            // 其余服务商的价格变动频繁，不内置假数字：填了才显示成本
            new Provider("openai", "OpenAI", "https://api.openai.com/v1",
                    "gpt-4o-mini", false, 0, 0, 0),
            new Provider("minimax", "MiniMax", "https://api.minimax.chat/v1",
                    "MiniMax-M4", false, 0, 0, 0),
            new Provider("kimi", "月之暗面 Kimi", "https://api.moonshot.cn/v1",
                    "kimi-k2-turbo-preview", false, 0, 0, 0),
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

    public static Provider byId(String id) {
        for (Provider p : ALL) if (p.id.equals(id)) return p;
        return ALL[0];
    }

    public static String providerId(Context c) {
        return Prefs.get(c).getString("llm_provider", "deepseek");
    }

    public static String baseUrl(Context c) {
        return Prefs.get(c).getString("base_url", DeepSeekClient.BASE);
    }

    public static String model(Context c) {
        return Prefs.get(c).getString("model", "deepseek-flash");
    }

    /** 发不发 DeepSeek 专有字段。自定义服务商按"不发"处理，兼容性优先。 */
    public static boolean extras(Context c) {
        return byId(providerId(c)).extras;
    }

    /** 把当前服务商的单价装进客户端（未知就是全 0 → 界面显示"—"）。 */
    public static void applyPrice(Context c) {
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
    public static void use(Context c, Provider p) {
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

    // ===================== 从 key 形状认服务商 =====================
    //
    // 只做**本地字符串判断**：不联网、不拿 key 去试探任何厂商。
    //
    // 为什么不全认：DeepSeek / OpenAI / Kimi / 通义 / 硅基 的 key 都是 "sk-" + 一串
    // 随机字符，长得一模一样。能凭形状认出来的只有 GLM（"id.secret"）和 MiniMax（JWT）。
    // 其余交给用户在对话框里选厂家 —— 认错比不认更糟，而"猜"的唯一收益只是省一次点击，
    // 不值得拿密钥去换。
    /** 形状能认出来的服务商；认不出返回 null（不代表 key 无效）。 */
    public static Provider detectByFormat(String key) {
        if (key == null) return null;
        String k = key.trim();
        if (k.isEmpty()) return null;
        if (k.startsWith("sk-ant-") || k.startsWith("sk-or-")) return null;   // 这两家没接
        // GLM：<32 hex>.<32 hex>，不带 sk- 前缀
        if (!k.startsWith("sk-") && k.indexOf('.') > 0) {
            String[] p = k.split("\\.");
            if (p.length == 2 && p[0].length() >= 16 && p[1].length() >= 8) return byId("glm");
        }
        // MiniMax：JWT，三段点分且很长
        if (k.length() > 100 && k.split("\\.").length == 3) return byId("minimax");
        return null;
    }

}
