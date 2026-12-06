package com.dshnative;

import android.content.Context;

/**
 * 服务包：模型接入。
 *
 * 这个包没有工具，只有一个服务：`llm`。
 * 它证明"非工具能力也能是包"——以前 LLM 客户端是 Agent 里 new 出来的字段，
 * 换服务商要改 Agent；现在换实现类 + 换个包就行。
 */
final class PkgLlm {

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

    static Kernel.Pkg install(Context c, Llm impl) {
        Kernel.Pkg p = new Kernel.Pkg("llm", "模型接入");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.services.add(new Kernel.Service("llm", impl));
        p.sections.add(new ModelSection());
        Kernel.register(p);
        return p;
    }
}
