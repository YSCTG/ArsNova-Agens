package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：模型接入。
 *
 * 这个包没有工具，只有一个服务：`llm`。
 * 它证明"非工具能力也能是包"——以前 LLM 客户端是 Agent 里 new 出来的字段，
 * 换服务商要改 Agent；现在换实现类 + 换个包就行。
 */
public final class PkgLlm {

    private PkgLlm() {}

    /** 设置页「模型服务」：选服务商、改地址与模型。 */
    static final class ModelSection implements Kernel.SettingsSection {
        public String id() { return "llmsvc"; }
        public String title() { return "模型服务"; }
        public int order() { return 70; }

        public void fill(final Context c, android.widget.LinearLayout card, final Kernel.Rows r) {
            final LlmCfg.Provider cur = LlmCfg.byId(LlmCfg.providerId(c));
            r.row("当前：" + cur.label, LlmCfg.baseUrl(c) + " · " + LlmCfg.model(c), null);

            String[] labels = new String[LlmCfg.ALL.length];
            for (int i = 0; i < LlmCfg.ALL.length; i++) labels[i] = LlmCfg.ALL[i].label;
            r.choose("服务商", "换一家就换地址和模型；密钥要自己换成那家的", labels,
                    new Kernel.OnPick() {
                        @Override public void pick(int i) {
                            LlmCfg.use(c, LlmCfg.ALL[i]);
                            LlmCfg.applyPrice(c);
                        }
                    });

            // 模型：默认旗舰，但允许换（便宜/快/或不支持工具调用时退回）
            final java.util.List<LlmCfg.Model> ms = LlmCfg.modelsFor(cur.id);
            if (!ms.isEmpty()) {
                String[] ml = new String[ms.size()];
                String cm = LlmCfg.model(c);
                for (int i = 0; i < ms.size(); i++) {
                    // 标出当前选中的那个（否则用户看不出现在用的是哪一支）
                    ml[i] = ms.get(i).label + (ms.get(i).id.equals(cm) ? "（当前）" : "");
                }
                r.choose("模型", "默认是这家最强的；想省钱或工具调用不兼容时换", ml,
                        new Kernel.OnPick() {
                            @Override public void pick(int i) {
                                Prefs.get(c).edit().putString("model", ms.get(i).id).apply();
                                LlmCfg.applyPrice(c);
                            }
                        });
            }

            // 单价：不内置假数字，用户自己填；填了才显示成本
            java.util.List<Kernel.Field> pf = new java.util.ArrayList<>();
            android.content.SharedPreferences sp = Prefs.get(c);
            pf.add(new Kernel.Field("price_hit", "命中缓存输入（USD / 1M tokens，可空）",
                    String.valueOf(sp.getFloat("price_hit", (float) cur.hit)), false));
            pf.add(new Kernel.Field("price_miss", "未命中输入（USD / 1M tokens）",
                    String.valueOf(sp.getFloat("price_miss", (float) cur.miss)), false));
            pf.add(new Kernel.Field("price_out", "输出（USD / 1M tokens）",
                    String.valueOf(sp.getFloat("price_out", (float) cur.out)), false));
            r.form("单价", DeepSeekClient.Usage.priced() ? "当前：" + money(c) : "未填：成本显示 \u2014",
                    "填单价", pf, new Kernel.OnFormSave() {
                        @Override public void save(java.util.Map<String, String> v) {
                            android.content.SharedPreferences.Editor e = Prefs.get(c).edit();
                            e.putFloat("price_hit", parse(v.get("price_hit")));
                            e.putFloat("price_miss", parse(v.get("price_miss")));
                            e.putFloat("price_out", parse(v.get("price_out")));
                            e.apply();
                            LlmCfg.applyPrice(c);
                        }
                    });

            java.util.List<Kernel.Field> fs = new java.util.ArrayList<>();
            fs.add(new Kernel.Field("base_url", "接口地址（含 /v1 这类前缀）",
                    LlmCfg.baseUrl(c), false));
            fs.add(new Kernel.Field("model", "模型名", LlmCfg.model(c), false));
            r.form("接口地址与模型", "OpenAI 兼容的服务都能用", "改地址 / 改模型", fs,
                    new Kernel.OnFormSave() {
                        @Override public void save(java.util.Map<String, String> v) {
                            String base = v.get("base_url");
                            String model = v.get("model");
                            android.content.SharedPreferences.Editor e = Prefs.get(c).edit();
                            if (base != null && !base.trim().isEmpty()) {
                                e.putString("base_url", base.trim());
                            }
                            if (model != null && !model.trim().isEmpty()) {
                                e.putString("model", model.trim());
                            }
                            // 手改过就不再算某个预设
                            e.putString("llm_provider", "custom");
                            e.apply();
                        }
                    });
        }
    }

    private static float parse(String s) {
        try { return Float.parseFloat(s == null ? "" : s.trim()); } catch (Throwable e) { return 0f; }
    }

    /** 一行"现在按什么价算"的说明。 */
    private static String money(Context c) {
        return String.format("%.4f / %.4f / %.4f USD 每 1M",
                DeepSeekClient.PRICE_HIT, DeepSeekClient.PRICE_MISS, DeepSeekClient.PRICE_OUT);
    }

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("llm", "模型接入");
        p.label = "模型接入";
        p.hint = "当前服务商与上下文窗口";
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        Llm impl = LlmBridge.get();
        if (impl == null) return;   // 宿主还没建好客户端
        p.services.add(new Kernel.Service("llm", impl));
        p.sections.add(new ModelSection());
        Kernel.register(p);
    }
}
