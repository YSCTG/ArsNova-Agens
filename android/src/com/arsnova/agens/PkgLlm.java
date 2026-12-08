package com.arsnova.agens;

import android.content.Context;
import android.app.Activity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.EditText;
import android.view.View;
import android.view.ViewGroup;
import android.util.TypedValue;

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

            String[] labels = new String[LlmCfg.ALL.length];
            for (int i = 0; i < LlmCfg.ALL.length; i++) labels[i] = LlmCfg.ALL[i].label;
            r.choose("服务商", cur.label + " · 换家会换地址与默认模型", labels,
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
                r.choose("模型", cm + (LlmCfg.currentModel(c) != null
                                && LlmCfg.currentModel(c).hasEffort() ? " · 支持推理档" : ""), ml, new Kernel.OnPick() {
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
            r.row("刷新模型清单", LlmCfg.modelsSource(c),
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
            r.form("接口地址与模型", LlmCfg.baseUrl(c) + " · OpenAI 兼容都能用", "改地址 / 改模型", fs,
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
        // 首启配 key 那一屏由这里提供
        SetupBridge.set(new SetupUi() {
            @Override public void showKeyScreen(Activity a, SetupUi.Ctx ctx) { new KeyScreen().showKeyScreen(a, ctx); }
        });
    }

    /** 首启配 key 的一屏。 */
    static final class KeyScreen {
    public void showKeyScreen(android.app.Activity a, com.arsnova.agens.SetupUi.Ctx ctx) {
        ctx.onOpen();
        android.util.Log.i("ARNSTART", "askKey 打开对话框");
        final android.app.Dialog d = new android.app.Dialog(a,
                android.R.style.Theme_DeviceDefault_NoActionBar);
        android.view.Window w = d.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(0xFFF4F3F1);
        page.setPadding(ctx.dp(34), ctx.dp(60), ctx.dp(34), ctx.dp(28));

        TextView brand = new TextView(a);
        brand.setText("ARSNOVA\nEVERYTHING IS A PLUGIN\nAGENS");
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        brand.setTextColor(0xFF1B1B1C);
        brand.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brand.setLineSpacing(ctx.dp(2), 1f);
        page.addView(brand);

        TextView rev = new TextView(a);
        rev.setText("REV 0.1.0 · IDENTITY");
        rev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        rev.setTypeface(android.graphics.Typeface.MONOSPACE);
        rev.setLetterSpacing(0.16f);
        rev.setTextColor(0xFF9A9A9E);
        rev.setPadding(0, ctx.dp(12), 0, 0);
        page.addView(rev);

        View bar = new View(a);
        bar.setBackgroundColor(0xFFE46F24);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ctx.dp(54), ctx.dp(2));
        barLp.topMargin = ctx.dp(7);
        bar.setLayoutParams(barLp);
        page.addView(bar);

        TextView title = new TextView(a);
        title.setText("身份资料确认");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setLetterSpacing(0.12f);
        title.setTextColor(0xFF1B1B1C);
        title.setPadding(0, ctx.dp(16), 0, ctx.dp(4));
        page.addView(title);

        TextView sub = new TextView(a);
        sub.setText("IDENTITY VERIFICATION · API KEY");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        sub.setTypeface(android.graphics.Typeface.MONOSPACE);
        sub.setLetterSpacing(0.3f);
        sub.setTextColor(0xFF5C5C60);
        page.addView(sub);

        // —— 先选厂家：选了就等于定了地址和默认模型，不用再填 URL ——
        final String[] picked = { LlmCfg.providerId(a) };
        LinearLayout chips = new LinearLayout(a);
        chips.setOrientation(LinearLayout.VERTICAL);
        chips.setPadding(0, ctx.dp(14), 0, 0);
        final java.util.List<TextView> chipViews = new java.util.ArrayList<>();
        final java.util.List<String> chipIds = new java.util.ArrayList<>();
        final Runnable[] paint = new Runnable[1];
        paint[0] = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < chipViews.size(); i++) {
                    TextView c = chipViews.get(i);
                    boolean on = chipIds.get(i).equals(picked[0]);
                    android.graphics.drawable.GradientDrawable bg =
                            new android.graphics.drawable.GradientDrawable();
                    bg.setColor(on ? 0xFFE46F24 : 0x00000000);
                    bg.setStroke(ctx.dp(1), on ? 0xFFE46F24 : 0x33000000);
                    c.setBackground(bg);
                    c.setTextColor(on ? 0xFFFFFFFF : 0xFF1B1B1C);
                }
            }
        };
        LinearLayout chipRow = null;
        for (final LlmCfg.Provider prov : LlmCfg.ALL) {
            TextView chip = new TextView(a);
            chip.setText(prov.label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setGravity(android.view.Gravity.CENTER);
            chip.setPadding(ctx.dp(10), ctx.dp(7), ctx.dp(10), ctx.dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = ctx.dp(6);
            lp.bottomMargin = ctx.dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    picked[0] = prov.id;
                    paint[0].run();
                }
            });
            chipViews.add(chip);
            chipIds.add(prov.id);
            if (chipViews.size() % 3 == 1) {
                chipRow = new LinearLayout(a);
                chipRow.setOrientation(LinearLayout.HORIZONTAL);
                chips.addView(chipRow);
            }
            if (chipRow != null) chipRow.addView(chip);
        }
        paint[0].run();
        page.addView(chips);

        final EditText input = new EditText(a);
        input.setHint("sk-...");
        input.setText(Secret.get(Prefs.get(a)));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        input.setTextColor(0xFF1B1B1C);
        input.setHintTextColor(0xFFAAAAAE);
        input.setBackgroundColor(0x00000000);
        input.setPadding(0, ctx.dp(18), 0, ctx.dp(12));
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s0, int st, int c, int a3) {}
            @Override public void onTextChanged(CharSequence s0, int st, int b3, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                LlmCfg.Provider guess = LlmCfg.detectByFormat(e == null ? "" : e.toString());
                if (guess != null && !guess.id.equals(picked[0])) {
                    picked[0] = guess.id;
                    paint[0].run();
                }
            }
        });
        page.addView(input);
        View line = new View(a);
        line.setBackgroundColor(0x33000000);
        page.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ctx.dp(1))));

        TextView note = new TextView(a);
        note.setText("先选厂家（地址和默认模型跟着换），再粘 key。\n存进 Android Keystore 加密存储，只在本机。");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        note.setTextColor(0xFF9A9A9E);
        note.setPadding(0, ctx.dp(12), 0, 0);
        page.addView(note);

        View gap = new View(a);
        gap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(34)));
        page.addView(gap);

        LinearLayout foot = new LinearLayout(a);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(android.view.Gravity.CENTER_VERTICAL);
        foot.setPadding(0, ctx.dp(6), 0, 0);
        foot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View filler = new View(a);
        filler.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(filler);

        TextView skip = new TextView(a);
        skip.setText("稍后  LATER");
        skip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        skip.setTypeface(android.graphics.Typeface.MONOSPACE);
        skip.setLetterSpacing(0.16f);
        skip.setTextColor(0xFF9A9A9E);
        skip.setPadding(0, ctx.dp(10), ctx.dp(18), ctx.dp(10));
        skip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.get(a).edit()
                        .putBoolean("startup_key_asked", true).apply();
                android.util.Log.i("ARNSTART", "askKey 关闭（用户点了跳过）");
                ctx.onClose();
                d.dismiss();
                ctx.onResumeSplash();
                if (ctx.animationDone()) ctx.onDone();
            }
        });
        foot.addView(skip);

        TextView ok = new TextView(a);
        ok.setText("确认身份  CONFIRM");
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        ok.setTypeface(android.graphics.Typeface.MONOSPACE);
        ok.setLetterSpacing(0.16f);
        ok.setTextColor(0xFF1B1B1C);
        ok.setPadding(ctx.dp(18), ctx.dp(10), ctx.dp(18), ctx.dp(10));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(ctx.dp(1), 0xFF1B1B1C);
        ok.setBackground(gd);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String k = input.getText().toString().trim();
                if (k.isEmpty()) {
                    android.widget.Toast.makeText(a, "先粘一个 key",
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                LlmCfg.use(a, LlmCfg.byId(picked[0]));
                LlmCfg.applyPrice(a);
                Secret.put(Prefs.get(a), k);
                Prefs.get(a).edit()
                        .putBoolean("startup_key_asked", true).apply();
                android.util.Log.i("ARNSTART", "askKey 关闭（用户点了跳过）");
                android.util.Log.i("ARNSTART", "askKey 关闭（用户保存了 key）");
                ctx.onClose();
                d.dismiss();
                ctx.onResumeSplash();
                if (ctx.animationDone()) ctx.onDone();
            }
        });
        foot.addView(ok);

        page.addView(foot);

        TextView powered = new TextView(a);
        powered.setText("POWERED BY DEEPSEEK");
        powered.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
        powered.setTypeface(android.graphics.Typeface.MONOSPACE);
        powered.setLetterSpacing(0.16f);
        powered.setTextColor(0xFFA9A9AD);
        powered.setSingleLine(true);
        powered.setPadding(0, ctx.dp(26), 0, 0);
        page.addView(powered);

        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.setBackgroundColor(0xFFF4F3F1);
        sv.addView(page);
        d.setContentView(sv);
        d.setCancelable(false);
        d.show();
        android.util.Log.i("ARNSTART", "askKey show() 之后");
    }
    }
}
