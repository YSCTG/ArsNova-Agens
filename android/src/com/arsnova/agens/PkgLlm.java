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
        public int order() { return 15; }

        public void fill(final Context c, android.widget.LinearLayout card, final Kernel.Rows r) {
            final LlmCfg.Provider cur = LlmCfg.byId(LlmCfg.providerId(c));
            final LlmCfg.Model nowModel = LlmCfg.currentModel(c);
            r.row("当前：" + cur.label,
                    LlmCfg.model(c) + " · " + LlmCfg.baseUrl(c)
                            + (nowModel == null ? "" : (nowModel.hasEffort() ? " · 支持推理档" : " · 无推理档")),
                    null);

            String[] labels = new String[LlmCfg.ALL.length];
            for (int i = 0; i < LlmCfg.ALL.length; i++) labels[i] = LlmCfg.ALL[i].label;
            r.choose("服务商", "换一家就换地址和模型；密钥要自己换成那家的", labels,
                    new Kernel.OnPick() {
                        @Override public void pick(int i) {
                            LlmCfg.use(c, LlmCfg.ALL[i]);
                            LlmCfg.applyPrice(c);
                        }
                    });

            // 模型：清单优先用"从服务商拉回来的真实清单"，没有再用内置
            final java.util.List<LlmCfg.Model> ms = LlmCfg.models(c);
            final String cm = LlmCfg.model(c);
            if (!ms.isEmpty()) {
                String[] ml = new String[ms.size()];
                int curIdx = -1;
                for (int i = 0; i < ms.size(); i++) {
                    boolean on = ms.get(i).id.equals(cm);
                    if (on) curIdx = i;
                    LlmCfg.Model m = ms.get(i);
                    // 带上 id 与推理档能力：换模型时最该看的就是这两样
                    ml[i] = m.label + (m.hasEffort() ? " · 支持推理档" : "")
                            + (on ? "  ● 当前" : "") + "\n    " + m.id;
                }
                if (curIdx < 0) {
                    // 当前模型不在清单里（常见：手动填的，或模型已下线）
                    ml = java.util.Arrays.copyOf(ml, ml.length + 1);
                    ml[ml.length - 1] = "（当前模型不在清单里：" + cm + "）";
                }
                r.choose("模型", LlmCfg.modelsSource(c), ml, new Kernel.OnPick() {
                    @Override public void pick(int i) {
                        if (i >= 0 && i < ms.size()) {
                            LlmCfg.setModel(c, cur.id, ms.get(i).id);
                            LlmCfg.applyPrice(c);
                        }
                    }
                });
            } else {
                r.row("模型", "这家没有内置清单，用下面的输入框手填", null);
            }

            // 从服务商拉真实清单（要 key；放到后台，别卡界面）
            r.row("刷新模型清单", "用你的 key 问服务商要一份真的清单，" + LlmCfg.modelsSource(c),
                    new android.view.View.OnClickListener() {
                        @Override public void onClick(final android.view.View v) {
                            ((SettingsActivity) c).toastPub("正在向 " + cur.label + " 要清单…");
                            new Thread(new Runnable() {
                                @Override public void run() {
                                    final int got = LlmCfg.fetchModels(c);
                                    ((android.app.Activity) c).runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            if (got > 0) {
                                                ((SettingsActivity) c).toastPub("拉到 " + got + " 个模型");
                                                try { ((SettingsActivity) c).recreate(); } catch (Throwable ignored) {}
                                            } else if (got == -1) {
                                                ((SettingsActivity) c).toastPub("先填 API key 才能拉清单");
                                            } else if (got == -3) {
                                                ((SettingsActivity) c).toastPub("这个服务商没给清单（返回里没有 data）");
                                            } else {
                                                ((SettingsActivity) c).toastPub("拉取失败：网络或地址不对");
                                            }
                                        }
                                    });
                                }
                            }).start();
                        }
                    });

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
        // 注意：设置节不依赖"客户端已建好"。
        // 以前这里 impl == null 就直接 return，结果连「模型服务」这一节都不注册 ——
        // 没先发过消息的用户在设置里根本找不到它。
        Llm impl = LlmBridge.get();
        if (impl != null) p.services.add(new Kernel.Service("llm", impl));
        p.sections.add(new ModelSection());
        Kernel.register(p);
    }
}
