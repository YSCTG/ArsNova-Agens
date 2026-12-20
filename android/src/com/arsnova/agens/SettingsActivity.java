package com.arsnova.agens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.graphics.Typeface;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.Switch;
import java.io.File;
import java.util.List;
import android.view.Gravity;
import android.view.View;
import org.json.JSONObject;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 设置页：模式、插件、推理等级、MCP、定时、环境、关于。 */
public class SettingsActivity extends Activity {

    private SharedPreferences prefs;
    private LinearLayout content;
    private ScrollView scrollView;
    private boolean showMcpForm, showSchedForm, showKeyForm, showGhForm;
    private EditText fA, fB, fC;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("arsnova", MODE_PRIVATE);
        // 支持从外部直接导入：am start … --es import_src "lodash" 或一个清单 URL —— 必须带外部指令令牌
        // （与 MainActivity 的 prompt / import_src 同一把令牌；adb shell 可用 --es token <令牌>）
        String direct = getIntent() == null ? null : getIntent().getStringExtra("import_src");
        if (direct != null && !direct.trim().isEmpty()) {
            if (MainActivity.extAllowed(this, getIntent())) {
                prefs.edit().putString("market_pending", direct.trim()).apply();
            } else {
                android.util.Log.w("ARNSEC", "拒绝了无令牌的 import_src（设置页）");
            }
            getIntent().removeExtra("import_src");
        }
        int bg = getColor(R.color.bg_base);
        Window w = getWindow();
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        int flags = w.getDecorView().getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int night = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        if (night == android.content.res.Configuration.UI_MODE_NIGHT_YES) {
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        w.getDecorView().setSystemUiVisibility(flags);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg_base));
        root.addView(toolbar());

        ScrollView sv = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(6), 0, dp(28));
        sv.addView(content);
        scrollView = sv;
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        build();
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private View toolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(10), dp(16), dp(10));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        back.setTextColor(getColor(R.color.label_secondary));
        back.setPadding(dp(10), dp(2), dp(12), dp(6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(getColor(R.color.label_primary));
        bar.addView(title);

        View sp = new View(this);
        bar.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView ver = new TextView(this);
        ver.setText("v" + versionName());
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        ver.setTextColor(getColor(R.color.label_caption));
        bar.addView(ver);

        View div = new View(this);
        div.setBackgroundColor(getColor(R.color.border_l1));
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrap.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return wrap;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    // ---------------- 组件 ----------------


    /** 是否已在电池优化白名单里。不在就直说，用户才能判断要不要点。 */
    private String batteryOptHint() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getSystemService(POWER_SERVICE);
            boolean ok = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            return ok ? "已允许后台不受限（锁屏可继续跑）" : "未允许：点这里申请，否则锁屏后可能被系统掐断";
        } catch (Throwable t) {
            return "无法读取（系统版本限制）";
        }
    }

    private void askIgnoreBattery() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                android.widget.Toast.makeText(this, "请到系统设置里允许本应用后台运行",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }


    /** 拉远程目录：URL 存在 prefs.market_url，拉回来写 files/market-cache.json。 */

    /** 目录来源：填一个返回 market JSON 的地址；留空则回到内置示例目录。 */

    /** 从电脑版插件导入：走 npm 元数据 → Native 技能包。 */
    /**
     * 添加来源：一个 npm 包名，或一个返回 Native 清单/目录的 URL。
     * 导入后自动转译（补全字段、把用法变成技能、标注不可执行部分），并进入「已安装」。
     */
    private void importFromDesktop() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("npm 包名 或 https://…/market.json");
        input.setTextSize(13);
        input.setSingleLine(true);
        final DialogInterface.OnClickListener pos = new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String src = input.getText().toString().trim();
                        if (src.isEmpty()) return;
                        toast("正在导入…");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                final StringBuilder log = new StringBuilder();
                                int ok = 0;
                                if (src.startsWith("http://") || src.startsWith("https://")) {
                                    java.util.List<JSONObject> list = DesktopImport.fromUrl(SettingsActivity.this, src);
                                    for (JSONObject m : list) {
                                        DesktopImport.install(SettingsActivity.this, m);
                                        ok++;
                                    }
                                    if (ok == 0) log.append("这个地址没有可用的插件清单");
                                } else {
                                    DesktopImport.Result r = DesktopImport.fromNpm(SettingsActivity.this, src);
                                    if (r.manifest != null) {
                                        DesktopImport.install(SettingsActivity.this, r.manifest);
                                        ok = 1;
                                    } else {
                                        log.append(r.error == null ? "转换失败" : r.error);
                                    }
                                }
                                final int done = ok;
                                final String msg = log.toString();
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (done > 0) {
                                            toast("已导入 " + done + " 个，去「已安装」看看（新会话生效）");
                                            recreate();
                                        } else {
                                            toast(msg.isEmpty() ? "导入失败" : msg);
                                        }
                                    }
                                });
                            }
                        }).start();
                    }
                };
        DossierDialog.build(this, "添加来源", "IMPORT SOURCE",
                formBody("两种都行：\n"
                        + "· npm 包名（如 @deepseek-ai/dsh-skill）：读取它的元数据与 README，\n"
                        + "  转成技能——JS 实现在手机上没有运行时，只能迁移\"怎么用\"。\n"
                        + "· Native 清单/目录 URL：按其声明的技能与 Python 工具安装，工具可直接用。", input),
                "取消", "导入")
                .onPositive(new Runnable() {
                    @Override public void run() { pos.onClick(null, 0); }
                })
                .onNegative(null)
                .show();
    }

    private void editMarketSource() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setText(prefs.getString("market_url", ""));
        input.setHint("https://…/market.json（留空用内置目录）");
        input.setTextSize(13);
        input.setSingleLine(true);
        DossierDialog.build(this, "插件目录来源", "MARKET SOURCE",
                formBody("任何返回 Native 清单 JSON 的地址都能当目录。留空 = 用内置示例。", input),
                "取消", "保存并刷新")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        prefs.edit().putString("market_url", input.getText().toString().trim()).apply();
                        refreshMarket();
                    }
                })
                .show();
    }

    private void refreshMarket() {
        final String url = prefs.getString("market_url", "");
        if (url == null || !url.startsWith("http")) {
            toast("先在设置里填目录 URL（或留空用内置目录）");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String body = null;
                try {
                    java.net.HttpURLConnection c =
                            (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(15000);
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    body = bo.toString("UTF-8");
                } catch (Throwable ignored) {}
                final String text = body;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (text == null || !text.trim().startsWith("{")) {
                            toast("拉取失败或格式不对");
                            return;
                        }
                        try {
                            java.io.FileOutputStream os = new java.io.FileOutputStream(
                                    new java.io.File(getFilesDir(), "market-cache.json"));
                            os.write(text.getBytes("UTF-8"));
                            os.close();
                            toast("目录已更新");
                            recreate();
                        } catch (Throwable t) {
                            toast("写入失败：" + t.getMessage());
                        }
                    }
                });
            }
        }).start();
    }


    /** 有 --es import_src 时，进来就开始导入并把结果写进"最近一次导入"。 */

    /** 插件配置：按声明的字段自动生成表单，不涉及任何 WebView / JS。 */
    /** 插件声明的钩子数量（用于判断要不要给它一个状态面板）。 */
    private int pluginHooks(org.json.JSONObject p) {
        org.json.JSONObject cap = p.optJSONObject("capabilities");
        org.json.JSONArray h = cap == null ? p.optJSONArray("hooks") : cap.optJSONArray("hooks");
        return h == null ? 0 : h.length();
    }

    private void openPluginConfig(final org.json.JSONObject plugin) {
        final String id = plugin.optString("id", "");
        final org.json.JSONArray fields = Market.settings(plugin);
        // 没有配置项也要能打开：钩子/审计面板同样在这里（status 面板）
        boolean anyInteraction = fields.length() > 0 || pluginHooks(plugin) > 0
                || Audit.read(this, plugin.optString("id", "")).length() > 0;
        if (!anyInteraction) { toast("这个插件没有配置项，也没有审计记录"); return; }
        final org.json.JSONObject cur = Market.cfg(this, plugin);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(4));
        final java.util.List<View> widgets = new java.util.ArrayList<>();
        final java.util.List<String> keys = new java.util.ArrayList<>();
        final java.util.List<String> types = new java.util.ArrayList<>();

        // ---- 状态（只读）：权限 / 指纹 / 拦截次数 ----
        try {
            String[] pm2 = Market.perms(plugin);
            int blocks = Audit.count(this, id, "拦截");
            String lastReason = Audit.last(this, id, "拦截");
            String sha = plugin.optString("_sha256", "");
            StringBuilder st = new StringBuilder();
            st.append("-net".equals(pm2[0]) ? "禁止联网" : "允许联网").append(" · ")
              .append("-shell".equals(pm2[1]) ? "禁止命令" : "允许命令");
            if (!sha.isEmpty()) st.append(" · 指纹 ").append(sha);
            st.append("\n钩子拦截 ").append(blocks).append(" 次");
            if (blocks > 0 && !lastReason.isEmpty()) {
                st.append("（最近：").append(lastReason).append("）");
            }
            TextView stv = new TextView(this);
            stv.setText(st.toString());
            stv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            stv.setTextColor(getColor(R.color.label_tertiary));
            stv.setPadding(0, 0, 0, dp(10));
            box.addView(stv);
        } catch (Throwable ignored) {}

        for (int i = 0; i < fields.length(); i++) {
            org.json.JSONObject f = fields.optJSONObject(i);
            if (f == null) continue;
            String key = f.optString("key", "");
            if (key.isEmpty()) continue;
            String label = f.optString("label", key);
            String type = f.optString("type", "string");

            TextView t = new TextView(this);
            t.setText(label);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(getColor(R.color.label_secondary));
            box.addView(t);

            if ("bool".equals(type)) {
                android.widget.Switch sw = new android.widget.Switch(this);
                sw.setChecked(cur.optBoolean(key, f.optBoolean("default", false)));
                sw.setTag(key);
                box.addView(sw);
                widgets.add(sw); keys.add(key); types.add("bool");
            } else {
                android.widget.EditText e = new android.widget.EditText(this);
                e.setText(cur.optString(key, f.optString("default", "")));
                e.setHint(f.optString("hint", ""));
                e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                if ("secret".equals(type)) {
                    e.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                } else if ("number".equals(type)) {
                    e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                            | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
                }
                box.addView(e);
                widgets.add(e); keys.add(key); types.add(type);
            }
        }

        final DialogInterface.OnClickListener pos = new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        org.json.JSONObject out = new org.json.JSONObject();
                        for (int i = 0; i < keys.size(); i++) {
                            try {
                                String key = keys.get(i);
                                View ctl = widgets.get(i);
                                if ("bool".equals(types.get(i))) {
                                    out.put(key, ((android.widget.Switch) ctl).isChecked());
                                } else if ("number".equals(types.get(i))) {
                                    String v = ((android.widget.EditText) ctl).getText().toString().trim();
                                    out.put(key, v.isEmpty() ? 0 : Double.parseDouble(v));
                                } else {
                                    out.put(key, ((android.widget.EditText) ctl).getText().toString());
                                }
                            } catch (Throwable ignored) {}
                        }
                        Market.saveCfg(SettingsActivity.this, id, out);
                        toast("已保存，新会话生效");
                        recreate();
                    }
                };
        DossierDialog.build(this, plugin.optString("name", id) + " 配置", "PLUGIN CONFIG",
                box, "取消", "保存")
                .onPositive(new Runnable() {
                    @Override public void run() { pos.onClick(null, 0); }
                })
                .onNegative(null)
                .show();
    }

    /**
     * 目录条目详情：装之前先看清要什么权限、能做什么。
     * 一键安装不该等于盲装。
     */
    private void showCatalogEntry(final org.json.JSONObject mp) {
        final String pid = mp.optString("id", "");
        boolean installed = Market.installed(this, pid);
        String instVer = installed ? Market.installedVersion(this, pid) : "";
        String catVer = mp.optString("version", "");
        boolean updatable = installed && Market.isNewerThan(catVer, instVer);

        StringBuilder sb = new StringBuilder();
        sb.append(mp.optString("description", "")).append("\n\n");

        String[] pm = Market.perms(mp);
        sb.append("权限：").append("-net".equals(pm[0]) ? "禁止联网" : "允许联网")
          .append(" · ").append("-shell".equals(pm[1]) ? "禁止命令" : "可执行命令").append("\n");

        org.json.JSONObject cap = mp.optJSONObject("capabilities");
        org.json.JSONArray tools = mp.optJSONArray("tools");
        org.json.JSONArray skills = mp.optJSONArray("skills");
        org.json.JSONArray sets = cap == null ? null : cap.optJSONArray("settings");
        org.json.JSONArray hooks = cap == null ? null : cap.optJSONArray("hooks");
        org.json.JSONObject mcp = cap == null ? null : cap.optJSONObject("mcp");

        StringBuilder capsb = new StringBuilder();
        if (tools != null && tools.length() > 0) capsb.append(tools.length()).append(" 个工具 · ");
        if (skills != null && skills.length() > 0) capsb.append(skills.length()).append(" 个技能 · ");
        if (mcp != null) capsb.append("MCP 服务 · ");
        if (hooks != null && hooks.length() > 0) capsb.append(hooks.length()).append(" 个钩子 · ");
        if (sets != null && sets.length() > 0) capsb.append(sets.length()).append(" 项配置 · ");
        if (capsb.length() == 0) capsb.append("无");
        else capsb.setLength(capsb.length() - 3);
        sb.append("能力：").append(capsb).append("\n");

        if (installed) {
            sb.append("当前安装：").append(instVer);
            if (updatable) sb.append(" → 目录 ").append(catVer);
        }
        sb.append("\n来源：").append(Market.sourceLabel(this));

        final String detailTitle = mp.optString("name", pid) + "  " + catVer;
        final String detailBody = sb.toString();
        if (!installed || updatable) {
            final boolean desktop = Market.isDesktopEntry(mp);
            DossierDialog.build(this, detailTitle, "PLUGIN DETAIL", msgBody(detailBody),
                    "关闭", updatable ? "更新" : (desktop ? "转换并安装（仅技能）" : "安装"))
                    .onNegative(null)
                    .onPositive(new Runnable() {
                        @Override public void run() {
                            if (desktop) {
                                toast("正在从 npm 拉取并转换…");
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        final String err = Market.convertDesktop(SettingsActivity.this, mp);
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                toast(err == null ? "已转换并安装（技能），新会话生效" : err);
                                                recreate();
                                            }
                                        });
                                    }
                                }).start();
                            } else {
                                Market.install(SettingsActivity.this, mp);
                                toast("已安装，新会话生效");
                                recreate();
                            }
                        }
                    })
                    .show();
        } else {
            DossierDialog.build(this, detailTitle, "PLUGIN DETAIL", msgBody(detailBody),
                    "关闭", "卸载")
                    .onNegative(null)
                    .onPositive(new Runnable() {
                        @Override public void run() {
                            Market.uninstall(SettingsActivity.this, pid);
                            toast("已卸载，新会话生效");
                            recreate();
                        }
                    })
                    .show();
        }
    }


    /**
     * Android shell（adb）：用户显式开闸 + 配对/连接。
     *
     * 这里的每一步都对应真机上必须做的事：adbd 得先在 TCP 上监听，
     * 无线调试还要一次配对码；拿到的是 shell（uid 2000），不是 root。
     */

    /**
     * 编好的 APK 列表：每行能看到大小/时间/是否已装，并且能装能删。
     *
     * 以前是一个 setItems 对话框：点一下直接装，没有任何删除入口，也看不出装没装过。
     */
    private void showBuiltApks() {
        final java.util.List<File> apks = Apks.all(this);
        if (apks.isEmpty()) {
            toast("还没有编好的 APK：先生成项目（app_new）再编（app_build / app_run）");
            return;
        }

        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (6 * d));

        final AlertDialog[] holder = new AlertDialog[1];
        for (final File apk : apks) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, (int) (10 * d), 0, (int) (10 * d));

            TextView name = new TextView(this);
            name.setText(Apks.projectName(apk));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTextColor(getColor(R.color.label_primary));
            row.addView(name);

            String installed = Apks.installedVersion(this, apk);
            String meta = Apks.humanSize(apk.length()) + " · "
                    + new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                        .format(new java.util.Date(apk.lastModified()))
                    + (installed == null ? " · 未安装"
                        : (" · 已安装" + (installed.isEmpty() ? "" : " " + installed)));
            TextView sub = new TextView(this);
            sub.setText(meta);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            sub.setTextColor(getColor(R.color.label_tertiary));
            sub.setPadding(0, (int) (2 * d), 0, (int) (6 * d));
            row.addView(sub);

            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            TextView install = new TextView(this);
            install.setText(installed == null ? "安装" : "重装");
            install.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            install.setTextColor(getColor(R.color.accent));
            install.setPadding((int) (14 * d), (int) (6 * d), (int) (14 * d), (int) (6 * d));
            install.setBackgroundResource(R.drawable.bg_chip);
            install.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.install(SettingsActivity.this, apk);
                    if (err != null) toast(err);
                    else recreate();
                }
            });
            btns.addView(install);

            TextView share = new TextView(this);
            share.setText("分享");
            share.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            share.setTextColor(getColor(R.color.label_secondary));
            share.setPadding((int) (14 * d), (int) (6 * d), (int) (14 * d), (int) (6 * d));
            share.setBackgroundResource(R.drawable.bg_chip);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = (int) (8 * d);
            share.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.share(SettingsActivity.this, apk);
                    if (err != null) toast(err);
                }
            });
            btns.addView(share, slp);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            del.setTextColor(getColor(R.color.danger));
            del.setPadding((int) (14 * d), (int) (6 * d), (int) (14 * d), (int) (6 * d));
            del.setBackgroundResource(R.drawable.bg_chip);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.leftMargin = (int) (8 * d);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    confirmDeleteApk(apk, holder[0]);
                }
            });
            btns.addView(del, dlp);

            row.addView(btns);
            box.addView(row);
            divider(box);
        }

        ScrollView sc = new ScrollView(this);
        sc.addView(box);
        DossierDialog.build(this, "编好的 App", "BUILD OUTPUT", sc, "关闭", null)
                .onNegative(null)
                .show();
    }

    /** 删除前问一句：只删安装包，还是连项目一起删。 */
    private void confirmDeleteApk(final File apk, final AlertDialog listDialog) {
        final String name = Apks.projectName(apk);
        DossierDialog.build(this, "删除 " + name, "DELETE PROJECT",
                msgBody("项目目录：" + apk.getParentFile().getAbsolutePath()
                        + "\n\n只删安装包，还是连源码一起删？"), "取消", "连项目一起删")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        int n = Apks.deleteProject(apk);
                        toast("已删除项目 " + name + "（" + n + " 个文件）");
                        if (listDialog != null) listDialog.dismiss();
                        recreate();
                    }
                })
                .withNeutral("只删 APK", new Runnable() {
                    @Override public void run() {
                        boolean ok = apk.delete();
                        toast(ok ? ("已删除 " + apk.getName()) : "删除失败");
                        if (listDialog != null) listDialog.dismiss();
                        recreate();
                    }
                })
                .show();
    }


    private void adbDialog() {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (20 * d), (int) (14 * d), (int) (20 * d), (int) (4 * d));

        TextView tip = new TextView(this);
        tip.setText("打开后，模型可以用 shell 身份（uid 2000）执行命令：\n"
                + "settings put · pm grant/install · screencap · dumpsys · logcat\n\n"
                + "前提（二选一）：\n"
                + "① 开发者选项 → 无线调试：把「IP 端口」和 6 位配对码填在下面，先配对再连接。\n"
                + "② 插一次电脑执行 adb tcpip 5555，然后直接连接 127.0.0.1:5555。\n\n"
                + "读不到别的应用私有目录——这是 shell，不是 root。");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setTextColor(getColor(R.color.label_secondary));
        tip.setPadding(0, 0, 0, (int) (10 * d));
        box.addView(tip);

        final CheckBox enable = new CheckBox(this);
        enable.setText("启用 Android shell");
        enable.setChecked(AdbCli.enabled(this));
        box.addView(enable);

        final EditText host = new EditText(this);
        host.setHint("IP:端口（例 192.168.1.7:37123，或 127.0.0.1:5555）");
        host.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(host);

        final EditText code = new EditText(this);
        code.setHint("6 位配对码（只有配对时需要）");
        code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(code);

        TextView state = new TextView(this);
        state.setText(AdbCli.status(this));
        state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        state.setTextColor(getColor(R.color.label_tertiary));
        state.setPadding(0, (int) (8 * d), 0, 0);
        box.addView(state);

        DossierDialog.build(this, "Android shell（adb）", "ADB OVER WIFI", box,
                "关闭", "连接")
                .onNegative(new Runnable() {
                    @Override public void run() {
                        AdbCli.setEnabled(SettingsActivity.this, enable.isChecked());
                        // 开了内置 shell，vdisplay_* 才可能进清单（VD 档就绪）：当前会话立刻重建一次工具表
                        try { Agent.rebuildActiveTools(); } catch (Throwable ignored) {}
                        recreate();
                    }
                })
                .onPositive(new Runnable() {
                    @Override public void run() {
                        AdbCli.setEnabled(SettingsActivity.this, enable.isChecked());
                        toast(AdbCli.connect(SettingsActivity.this, host.getText().toString()));
                        try { Agent.rebuildActiveTools(); } catch (Throwable ignored) {}
                        recreate();
                    }
                })
                .withNeutral("配对", new Runnable() {
                    @Override public void run() {
                        AdbCli.setEnabled(SettingsActivity.this, enable.isChecked());
                        toast(AdbCli.pair(SettingsActivity.this, host.getText().toString().trim(),
                                code.getText().toString().trim()));
                    }
                })
                .show();
    }

    private void runPendingImport() {
        final String src = prefs.getString("market_pending", "");
        if (src == null || src.isEmpty()) return;
        prefs.edit().remove("market_pending").apply();

        // 本地清单（file:// 或 /sdcard 路径）：离线安装
        if (src.startsWith("file://") || src.startsWith("/sdcard") || src.startsWith("/storage")) {
            String path = src.startsWith("file://") ? src.substring(7) : src;
            java.util.List<org.json.JSONObject> list = DesktopImport.fromFile(new java.io.File(path));
            if (list.isEmpty()) { toast("清单读不出来：" + path); return; }
            int n = 0;
            for (org.json.JSONObject m : list) { DesktopImport.install(this, m); n++; }
            toast("已导入 " + n + " 个本地插件");
            recreate();
            return;
        }

        // catalog:<url> = 把某个地址设为目录来源（便于分享"目录链接"、也便于自动化测试）
        if (src.startsWith("catalog:")) {
            String url = src.substring("catalog:".length()).trim();
            prefs.edit().putString("market_url", url).apply();
            new java.io.File(getFilesDir(), "market-cache.json").delete();
            toast("已设为目录来源，正在刷新…");
            refreshMarket();
            return;
        }
        toast("正在导入 " + src + " …");
        new Thread(new Runnable() {
            @Override public void run() {
                int ok = 0;
                String err = "";
                if (src.startsWith("http://") || src.startsWith("https://")) {
                    java.util.List<JSONObject> list = DesktopImport.fromUrl(SettingsActivity.this, src);
                    for (JSONObject m : list) { DesktopImport.install(SettingsActivity.this, m); ok++; }
                    if (ok == 0) err = "地址里没有可用的插件清单";
                } else {
                    DesktopImport.Result r = DesktopImport.fromNpm(SettingsActivity.this, src);
                    if (r.manifest != null) { DesktopImport.install(SettingsActivity.this, r.manifest); ok = 1; }
                    else err = r.error == null ? "转换失败" : r.error;
                }
                String stamp = new java.text.SimpleDateFormat("MM-dd HH:mm")
                        .format(new java.util.Date());
                prefs.edit().putString("market_last", stamp + " · " + src
                        + (ok > 0 ? " · 已导入 " + ok + " 个" : " · 失败：" + err)).apply();
                final int done = ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(done > 0 ? "已导入 " + done + " 个（新会话生效）" : "导入失败，见市场里的记录");
                        recreate();
                    }
                });
            }
        }).start();
    }

    /** 分区标题走渲染层：中文主字 + 等宽英文副标 + 橙线，和侧栏同一套。 */
    /** 从抽屉跳进来时滚到某个分区（按标题文字找）。 */
    private void scrollToSection(final String title) {
        if (scrollView == null || content == null) return;
        content.post(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < content.getChildCount(); i++) {
                    View ch = content.getChildAt(i);
                    if (ch instanceof TextView) {
                        CharSequence t = ((TextView) ch).getText();
                        if (t != null && title.equals(t.toString())) {
                            scrollView.smoothScrollTo(0, Math.max(0, ch.getTop() - 40));
                            return;
                        }
                    }
                }
            }
        });
    }

    private int sectionNo = 0;
    private int cards = 0;

    private void section(String title) {
        String zh = title, en = "";
        int dot = title.indexOf(" · ");
        if (dot > 0) { zh = title.substring(0, dot); en = title.substring(dot + 3); }
        LinearLayout box = Skin.section(this,
                String.format(java.util.Locale.US, "%02d", ++sectionNo), zh, en);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(Skin.S5);
        lp.rightMargin = dp(Skin.S5);
        content.addView(box, lp);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(new Skin.CardDrawable(this, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(Skin.S5);
        lp.rightMargin = dp(Skin.S5);
        lp.bottomMargin = dp(2);
        content.addView(c, lp);
        c.setAlpha(0f);
        c.setTranslationY(dp(8));
        c.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.min(6, cards++) * 26L)
                .setDuration(Skin.T_FADE)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
        return c;
    }

    private void divider(LinearLayout parent) {
        View d = Skin.dashed(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, dp(1)));
        lp.leftMargin = dp(Skin.S4);
        lp.rightMargin = dp(Skin.S4);
        parent.addView(d, lp);
    }

    /** 一行：左边标题 + 说明，右边是开关。 */
    private LinearLayout switchRow(LinearLayout parent, String label, String sub,
                           boolean checked, CompoundButton.OnCheckedChangeListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(12), dp(10));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.label_primary));
        text.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setTextColor(getColor(R.color.label_tertiary));
            s.setPadding(0, dp(2), 0, 0);
            text.addView(s);
        }
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Skin.SquareSwitch sw = new Skin.SquareSwitch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(l);
        row.addView(sw);
        parent.addView(row);
        return row;
    }

    /** 一行：标题 + 说明，可点。 */
    private void actionRow(LinearLayout parent, String label, String sub, View.OnClickListener l) {
        // 可点的行给一个右侧箭头：以前它和静态行长得一模一样，用户不知道能点。
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(android.view.Gravity.CENTER_VERTICAL);
        outer.setPadding(dp(16), dp(11), dp(16), dp(11));
        if (l != null) outer.setOnClickListener(l);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.label_primary));
        box.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setTextColor(getColor(R.color.label_tertiary));
            s.setPadding(0, dp(2), 0, 0);
            box.addView(s);
        }
        outer.addView(box, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (l != null) {
            // 符号由外观服务给（appearance 包说了算），宿主不写死
            String glyph = Skin.ui(this).rowAffordance();
            if (glyph != null && !glyph.isEmpty()) {
                TextView arrow = new TextView(this);
                arrow.setText(glyph);
                arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                arrow.setTextColor(Skin.ui(this).labelCaption());
                arrow.setPadding(dp(10), 0, 0, 0);
                outer.addView(arrow);
            }
        }
        parent.addView(outer);
    }

    // ---------------- 内联表单（替代系统默认对话框） ----------------

    private EditText field(LinearLayout parent, String hint, boolean multiline, boolean numeric) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setTextColor(getColor(R.color.label_primary));
        e.setHintTextColor(getColor(R.color.label_caption));
        e.setBackgroundResource(R.drawable.bg_field);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (multiline) {
            e.setMinLines(2);
            e.setGravity(Gravity.TOP);
        } else {
            e.setSingleLine(true);
        }
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(e, lp);
        return e;
    }

    private void formButtons(LinearLayout parent, String submit, View.OnClickListener ok,
                             final Runnable cancel) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(10), 0, 0);

        TextView c = new TextView(this);
        c.setText("取消");
        c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        c.setTextColor(getColor(R.color.label_tertiary));
        c.setPadding(dp(14), dp(8), dp(16), dp(8));
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancel.run(); }
        });
        row.addView(c);

        TextView s = new TextView(this);
        s.setText(submit);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        s.setTextColor(getColor(R.color.accent));
        s.setPadding(dp(12), dp(8), dp(4), dp(8));
        s.setOnClickListener(ok);
        row.addView(s);

        parent.addView(row);
    }
    // ---------------- 内容 ----------------

    /** 无障碍的两条路：系统页（可能要按音量键）或电脑上一条 adb（不需要按）。 */

    private void a11yHelp() {
        final String cmd =
                "adb shell settings put secure enabled_accessibility_services com.arsnova.agens/com.arsnova.agens.UiAgentService\n"
              + "adb shell settings put secure accessibility_enabled 1";
        DossierDialog.build(this, "开启无障碍", "ACCESSIBILITY",
                msgBody("方法一：点「打开系统设置」→ 无障碍 → 已下载的服务 → ArsNova Agens。\n"
                        + "华为可能要求按住音量上+下键 2 秒确认。\n\n"
                        + "方法二（音量键坏了就用这个）：手机连电脑，跑这两条：\n\n" + cmd),
                "关闭", "复制 adb 命令")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("adb", cmd));
                            toast("命令已复制");
                        }
                    }
                })
                .withNeutral("打开系统设置", new Runnable() {
                    @Override public void run() {
                        Compat.openAccessibility(SettingsActivity.this);
                    }
                })
                .show();
    }
    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == Screen.REQ_CONSENT) {
            String err = Screen.start(this, res, data);
            toast(err == null ? "截屏已授权" : err);
            build();
        }
    }



    /** 声明式宿主动作（设置页能接的那些）。 */
    private final ExtRenderer.HostActions settingsHostActions = new ExtRenderer.HostActions() {
        @Override public void onHostAction(String name, JSONObject data) {
            if (Builtins.ACTION_FILES.equals(name)) {
                try {
                    startActivity(new android.content.Intent(SettingsActivity.this,
                            FilesActivity.class));
                } catch (Throwable t) {
                    toast("打不开：" + t.getMessage());
                }
            }
        }
    };

    /** 诊断：版本 + 最近审计。让用户自己能看到"发生了什么"，不用靠猜。 */
    private void showDiag() {
        StringBuilder sb = new StringBuilder();
        sb.append("版本 ").append(versionName())
          .append(" · Android ").append(Build.VERSION.RELEASE)
          .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("会话 ").append(Session.list(this).size()).append(" 个\n\n");
        // 系统记录的退出原因：被杀时这里是唯一能说清"为什么断"的地方
        sb.append("\n最近被系统结束的记录：\n");
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.app.ActivityManager am =
                        (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                java.util.List<android.app.ApplicationExitInfo> infos =
                        am == null ? null : am.getHistoricalProcessExitReasons(getPackageName(), 0, 5);
                java.text.SimpleDateFormat f =
                        new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US);
                if (infos == null || infos.isEmpty()) {
                    sb.append("  （没有记录）\n");
                } else {
                    for (android.app.ApplicationExitInfo i : infos) {
                        if (i.getProcessName() != null && i.getProcessName().contains("sandboxed")) continue;
                        sb.append("  ").append(f.format(new java.util.Date(i.getTimestamp())))
                          .append("  理由=").append(i.getReason())
                          .append("  ").append(i.getDescription() == null ? "" : i.getDescription())
                          .append("\n");
                    }
                }
            } else {
                sb.append("  （系统版本太低，拿不到）\n");
            }
        } catch (Throwable t) {
            sb.append("  读取失败：").append(t.getMessage()).append("\n");
        }
        sb.append("\n");

        java.io.File log = new java.io.File(getFilesDir(), "audit.log");
        if (!log.isFile()) {
            sb.append("还没有审计记录。");
        } else {
            try {
                java.util.List<String> all = new java.util.ArrayList<>();
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(new java.io.FileInputStream(log), "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) all.add(line);
                br.close();
                int from = Math.max(0, all.size() - 30);
                sb.append("最近 ").append(all.size() - from).append(" 条（共 ").append(all.size()).append("）：\n\n");
                for (int i = from; i < all.size(); i++) sb.append(all.get(i)).append('\n');
            } catch (Exception e) {
                sb.append("读审计失败：").append(e.getMessage());
            }
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(sb.toString());
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(getColor(R.color.label_secondary));
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        int pad = dp2(16);
        sv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);
        DossierDialog.build(this, "诊断信息", "DIAGNOSTICS", sv, "关闭", null)
                .onNegative(null)
                .show();
    }

    /** 弹窗里那段灰色说明文字。 */
    /** 正文视图（给 dex 包用：它们要自己拼弹窗正文）。 */
    public android.widget.TextView msgBodyPub(String text) { return msgBody(text); }

    private android.widget.TextView msgBody(String text) {
        android.widget.TextView v = new android.widget.TextView(this);
        v.setText(text);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        v.setTextColor(0xFF8A8A8E);
        v.setLineSpacing(dp2(3), 1f);
        return v;
    }

    /** 档案板编号菜单。 */
    private android.widget.LinearLayout dlgMenu(String[] items,
            final android.content.DialogInterface.OnClickListener l, final DossierDialog[] ref) {
        android.widget.LinearLayout list = new android.widget.LinearLayout(this);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp2(13), 0, dp2(13));
            android.widget.TextView no = new android.widget.TextView(this);
            no.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            no.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f);
            no.setTypeface(android.graphics.Typeface.MONOSPACE);
            no.setTextColor(0xFFA9A9AD);
            no.setPadding(0, 0, dp2(12), 0);
            row.addView(no);
            android.widget.TextView label = new android.widget.TextView(this);
            label.setText(items[i]);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTextColor(0xFF1B1B1C);
            row.addView(label);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (ref[0] != null) ref[0].dismiss();
                    l.onClick(null, idx);
                }
            });
            list.addView(row);
            if (i < items.length - 1) {
                View hair = new View(this);
                hair.setBackgroundColor(0x14000000);
                list.addView(hair, new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        Math.max(1, (int) (0.7f * getResources().getDisplayMetrics().density))));
            }
        }
        return list;
    }

    /** 说明文字 + 输入控件。 */
    private android.widget.LinearLayout formBody(String msg, View field) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        if (msg != null && !msg.isEmpty()) box.addView(msgBody(msg));
        if (field != null) box.addView(field, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private int dp2(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void build() {
        runPendingImport();
        final int keepY = scrollView == null ? 0 : scrollView.getScrollY();
        content.removeAllViews();
        sectionNo = 0;
        cards = 0;

        // 品牌抬头（和启动动画同一套语言）
        content.addView(Skin.header(this, "设置", "SETTINGS · PREFERENCES"));

        // 模式
        // 包贡献的小节，按 order 排序；插件列表（order 20）夹在中间
        java.util.List<Kernel.SettingsSection> pkgSecs = new java.util.ArrayList<>();
        for (Kernel.Pkg pk : Kernel.packages()) {
            if (Kernel.isOn(this, pk)) pkgSecs.addAll(pk.sections);
        }
        java.util.Collections.sort(pkgSecs, new java.util.Comparator<Kernel.SettingsSection>() {
            @Override public int compare(Kernel.SettingsSection a, Kernel.SettingsSection b) {
                return a.order() - b.order();
            }
        });
        for (Kernel.SettingsSection sec : pkgSecs) {
            if (sec.order() >= 20) continue;
            renderPkgSection(sec);
        }


        // Python 包索引（给 py_install 装依赖用）
        // MCP
        // 定时

        // 关于
        // 扩展点驱动的设置项：内置的与插件的走同一个渲染器
        ExtRenderer.setHost(settingsHostActions);
        Builtins.registerOnce();
        for (Plugin p : Plugin.installed(this)) {
            if (Plugin.isOn(this, p.id)) p.registerContributions(this);
        }
        // 不再单列「插件贡献 · N」：界面本身已经是插件化的，
        // 内置项和插件项走同一个渲染器，再标一个来源计数只是噪音。
        int extCount = Ext.list(Ext.SETTINGS).size();

        for (Kernel.SettingsSection sec : pkgSecs) {
            if (sec.order() < 20) continue;
            // 一节渲染失败（比如跨加载器的 IllegalAccessError）不该让整页崩掉：
            // 把错误显示在这一节的位置上，人能看见、也能照着报给我。
            try {
                renderPkgSection(sec);
            } catch (Throwable t) {
                // 一节挂了不该整页崩：记日志 + 提示，其余节照常渲染
                android.util.Log.e("ARN", "设置节渲染失败：" + sec.id(), t);
                try { toast("一节设置没渲染出来：" + t); } catch (Throwable ignored) {}
            }
        }

        if (scrollView != null) {
            scrollView.post(new Runnable() {
                @Override public void run() { scrollView.scrollTo(0, keepY); }
            });
        }
    }

    private String brief(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }
    private void envRow(LinearLayout parent, boolean ok, String label, String sub, View.OnClickListener l) {
        actionRow(parent, (ok ? "✓  " : "✗  ") + label, sub, l);
    }

    private void setMode(Mode m) {
        getSharedPreferences("arsnova", MODE_PRIVATE).edit().putString("mode", m.id).apply();
        toast("已切到「" + m.label + "」，回主界面开新会话生效");
        build();
    }

    private void askMcp() {
        if (true) { showMcpForm = true; build(); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(0));
        final EditText etName = new EditText(this);
        etName.setHint("名字，如 studio");
        final EditText etUrl = new EditText(this);
        etUrl.setHint("http://host:port/mcp");
        box.addView(etName);
        box.addView(etUrl);
        DossierDialog.build(this, "添加 MCP server", "NEW MCP SERVER", box, "取消", "添加")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        String n = etName.getText().toString().trim();
                        String u = etUrl.getText().toString().trim();
                        if (n.isEmpty() || u.isEmpty()) { toast("名字和地址都要填"); return; }
                        Mcp.add(SettingsActivity.this, n, u);
                        build();
                    }
                })
                .show();
    }

    private void askSchedule() {
        if (true) { showSchedForm = true; build(); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(0));
        final EditText etName = new EditText(this);
        etName.setHint("名字，如 每日简报");
        final EditText etPrompt = new EditText(this);
        etPrompt.setHint("要它做什么");
        etPrompt.setMinLines(2);
        final EditText etMin = new EditText(this);
        etMin.setHint("间隔分钟，如 60");
        etMin.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(etName);
        box.addView(etPrompt);
        box.addView(etMin);
        DossierDialog.build(this, "新建定时任务", "NEW SCHEDULE", box, "取消", "创建")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        String n = etName.getText().toString().trim();
                        String p = etPrompt.getText().toString().trim();
                        int m;
                        try { m = Integer.parseInt(etMin.getText().toString().trim()); } catch (Exception e) { m = 60; }
                        if (n.isEmpty() || p.isEmpty()) { toast("名字和内容都要填"); return; }
                        Schedule.add(SettingsActivity.this, n, p, m);
                        build();
                    }
                })
                .show();
    }

    /** 给插件层用：卸载插件后重建工具清单（没有活动会话就跳过）。 */
    public static void rebuildToolsQuietly() {
        try { Agent.rebuildActiveTools(); } catch (Throwable ignored) {}
    }

    // —— 给包用的小入口（PkgEnv 之类的 section 需要） ——
    // 必须 public：env.dex / plugins.dex 里的设置节会跨加载器调用
    public void helpA11y() { a11yHelp(); }
    // —— 给 PkgPlugins 用的入口（搬设置页插件节时要用） ——
    public int reloadPluginsPub() { return Plugin.reload(SettingsActivity.this); }
    public void openPluginConfigPub(org.json.JSONObject np) { openPluginConfig(np); }
    public void confirmUninstallPub(org.json.JSONObject np, String id, String name) {
        DossierDialog dn = DossierDialog.build(SettingsActivity.this, "卸载 " + name, "UNINSTALL",
                msgBody("会删除这个插件的清单与技能，不可恢复。"), "取消", "卸载");
        dn.onNegative(null);
        dn.onPositive(new Runnable() {
            @Override public void run() {
                Market.uninstall(SettingsActivity.this, id);
                toast("已卸载");
                recreate();
            }
        });
        dn.show();
    }
    public int pluginHooksPub(org.json.JSONObject np) { return pluginHooks(np); }
    /** DSH 插件（Cordis）的知情同意：它跑的是外部 Node 代码，比钩子更重。 */
    public void confirmDshPub(final String pkgId, final String pluginName,
                       final android.widget.CompoundButton box) {
        StringBuilder sb = new StringBuilder();
        sb.append("这个插件的工具运行在**外部 Node 进程**里，用 Cordis 容器加载：\n\n");
        sb.append("· 名字：").append(pluginName).append("\n");
        sb.append("· 每次调用都会起一个 node 进程，跑插件的 handler\n");
        sb.append("· 它和这个 App **同一个身份**：能读你能读的文件，能联网\n\n");
        final String bare = pkgId.startsWith("dsh:") ? pkgId.substring(4) : pkgId;
        final boolean hasPost = DshBridge.hasPostinstall(this, bare);
        if (hasPost) {
            sb.append("\n**它带了 postinstall 脚本**，安装时没有执行；\n");
            sb.append("确认这次同意后会在插件目录里跑一次，输出会告诉你。\n");
        }
        sb.append("打开开关 = 你同意让它执行外部代码。关掉即停用，\n");
        sb.append("设置 → 插件 里随时可以收回。");
        DossierDialog d = DossierDialog.build(SettingsActivity.this,
                "允许运行外部 Node 插件？", "EXECUTE THIRD-PARTY CODE",
                msgBody(sb.toString()), "取消", "我了解风险");
        d.onNegative(new Runnable() {
            @Override public void run() { if (box != null) box.setChecked(false); }
        });
        d.onPositive(new Runnable() {
            @Override public void run() {
                Kernel.setOn(SettingsActivity.this, pkgId, true);
                Agent.rebuildActiveTools();
                Audit.record(SettingsActivity.this, pkgId, "exec", "允许运行外部 Node 插件");
                toast("已开启 · 每次调用都会记审计");
                // postinstall 只在同意之后跑，且不阻塞界面
                if (hasPost) {
                    toast("正在执行插件的 postinstall…");
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final String r = DshBridge.postinstall(SettingsActivity.this, bare);
                            Audit.record(SettingsActivity.this, pkgId, "postinstall",
                                    r == null ? "能力包没装载" : r);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    toast(r == null ? "postinstall 没跑成（能力包没装载）" : r);
                                }
                            });
                        }
                    }).start();
                }
                recreate();
            }
        });
        d.show();
    }

    /** 外部脚本的知情同意：列清楚会跑什么、从哪来、能干什么。 */
    public void confirmExecPub(final Plugin p, final android.widget.CompoundButton box) {
        StringBuilder sb = new StringBuilder();
        sb.append("这个插件会**原样执行**它自带的脚本。开启后：\n\n");
        org.json.JSONArray sc = p.manifest.optJSONArray("scripts");
        if (sc != null) {
            for (int i = 0; i < sc.length() && i < 8; i++) {
                org.json.JSONObject o = sc.optJSONObject(i);
                if (o == null) continue;
                String h = o.optString("sha256", "");
                sb.append("· ").append(o.optString("path", "?")).append("  ")
                  .append(h.length() > 8 ? h.substring(0, 8) : h).append("\n");
            }
            if (sc.length() > 8) sb.append("… 共 ").append(sc.length()).append(" 个\n");
        }
        sb.append("\n它和这个 App **同一个身份**运行：能读你能读的每个文件")
          .append("（会话记录、工作区都算），能联网把读到的东西发出去。\n\n")
          .append("脚本一旦升级（hash 变了），这次同意会自动失效，需要你重新确认。");
        DossierDialog d = DossierDialog.build(SettingsActivity.this,
                "允许执行外部代码？", "EXECUTE THIRD-PARTY CODE", msgBody(sb.toString()),
                "取消", "我了解风险");
        d.onNegative(new Runnable() {
            @Override public void run() { if (box != null) box.setChecked(false); }
        });
        d.onPositive(new Runnable() {
            @Override public void run() {
                PluginHooks.grant(SettingsActivity.this, p);
                toast("已开启 · 每次执行都会记审计");
                recreate();
            }
        });
        d.show();
    }

    /** 卸载界面插件（原生 uiplug 或独立进程 rplug）。 */
    public void confirmUninstallUiPub(final String id, String name, final boolean remote) {
        DossierDialog dn = DossierDialog.build(SettingsActivity.this,
                "卸载 " + name + " ?", "UNINSTALL",
                msgBody("界面插件的代码会从应用目录里删掉，侧栏那一行也会消失。"),
                "取消", "卸载");
        dn.onNegative(null);
        dn.onPositive(new Runnable() {
            @Override public void run() {
                if (remote) RemoteUi.uninstall(SettingsActivity.this, id);
                else UiPlugins.uninstall(SettingsActivity.this, id);
                toast("已卸载");
                recreate();
            }
        });
        dn.show();
    }

    public void confirmUninstallDshpPub(final Plugin p) {
        DossierDialog dl = DossierDialog.build(SettingsActivity.this,
                "卸载 " + p.name + " ?", "UNINSTALL",
                msgBody("插件文件会从 plugins/ 里删掉。"), "取消", "卸载");
        dl.onNegative(null);
        dl.onPositive(new Runnable() {
            @Override public void run() {
                Plugin.uninstall(SettingsActivity.this, p.id);
                toast("已卸载，开新会话生效");
                recreate();
            }
        });
        dl.show();
    }
    public void setModePub(Mode m) { setMode(m); }
    public void askMcpPub() { askMcp(); }
    public void toastPub(String s) { toast(s); }
    public void showDiagPub() { showDiag(); }
    public void adbDialogPub() { adbDialog(); }
    public void rebuildUi() { recreate(); }   // 包里的设置节跨加载器调用，必须 public

    /** 按契约把一个包小节渲染出来（宿主只做这一件事）。 */
    private void renderPkgSection(final Kernel.SettingsSection sec) {
        section(sec.title());
        final LinearLayout c2 = card();
        final boolean[] first = {true};
        sec.fill(this, c2, new Kernel.Rows() {
            @Override public void row(String label, String sub, View.OnClickListener click) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                actionRow(c2, label, sub, click);
                first[0] = false;
            }
            @Override public View toggle(String label, String sub, boolean on,
                                         CompoundButton.OnCheckedChangeListener l) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                LinearLayout row = switchRow(c2, label, sub, on, l);
                first[0] = false;
                return row;
            }
            @Override public void divider() { SettingsActivity.this.divider(c2); }
            @Override public void status(String label, String sub, boolean ok, View.OnClickListener click) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                envRow(c2, ok, label, sub, click);
                first[0] = false;
            }
            @Override public void input(String label, String sub, String value, final Kernel.OnSave save) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                actionRow(c2, label, sub, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        final android.widget.EditText in = new android.widget.EditText(SettingsActivity.this);
                        in.setText(value);
                        in.setSingleLine(true);
                        new AlertDialog.Builder(SettingsActivity.this).setTitle(label).setView(in)
                                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        save.save(in.getText().toString());
                                        toast("已保存");
                                    }
                                }).setNegativeButton("取消", null).show();
                    }
                });
                first[0] = false;
            }
            @Override public void choose(String label, String sub, final String[] options,
                                         final Kernel.OnPick onPick) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                actionRow(c2, label, sub, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // 用 App 自己的档案板弹窗列选项：系统 AlertDialog 是白底 + 系统字体，
                        // 和这里的纸色 + 细线 + 橙色短线完全两个画风，一弹出来就出戏。
                        LinearLayout box = new LinearLayout(SettingsActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        final DossierDialog[] holder = new DossierDialog[1];
                        for (int i = 0; i < options.length; i++) {
                            final int idx = i;
                            if (i > 0) SettingsActivity.this.divider(box);
                            LinearLayout item = new LinearLayout(SettingsActivity.this);
                            item.setOrientation(LinearLayout.VERTICAL);
                            item.setPadding(dp(2), dp(12), dp(2), dp(12));
                            TextView t = new TextView(SettingsActivity.this);
                            t.setText(options[i]);
                            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                            t.setTextColor(getColor(R.color.label_primary));
                            item.addView(t);
                            item.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v2) {
                                    if (holder[0] != null) holder[0].dismiss();
                                    onPick.pick(idx);
                                    toast("已保存");
                                    recreate();
                                }
                            });
                            box.addView(item);
                        }
                        android.widget.ScrollView sc = new android.widget.ScrollView(SettingsActivity.this);
                        sc.addView(box);
                        // 高度上限按屏幕算：固定 360dp 在长列表里会把最后一项顶到按钮下面
                        int cap = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
                        int h = Math.min(cap, Math.max(dp(60), options.length * dp(52)));
                        sc.setLayoutParams(new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, h));
                        DossierDialog dlg = DossierDialog.build(SettingsActivity.this,
                                label, "CHOOSE", sc, "取消", null);
                        holder[0] = dlg;
                        dlg.show();
                    }
                });
                first[0] = false;
            }
            @Override public void form(String label, String sub, final String title,
                                       final java.util.List<Kernel.Field> fields,
                                       final Kernel.OnFormSave onSave) {
                if (!first[0]) SettingsActivity.this.divider(c2);
                actionRow(c2, label, sub, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        LinearLayout box = new LinearLayout(SettingsActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        final java.util.List<EditText> inputs = new java.util.ArrayList<>();
                        for (Kernel.Field fd : fields) {
                            EditText e = field(box, fd.label, false, false);
                            e.setText(fd.value);
                            if (fd.secret) e.setTransformationMethod(
                                    android.text.method.PasswordTransformationMethod.getInstance());
                            inputs.add(e);
                        }
                        new AlertDialog.Builder(SettingsActivity.this).setTitle(title).setView(box)
                                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        java.util.Map<String, String> vals = new java.util.LinkedHashMap<>();
                                        for (int i = 0; i < fields.size(); i++) {
                                            vals.put(fields.get(i).key, inputs.get(i).getText().toString().trim());
                                        }
                                        onSave.save(vals);
                                        toast("已保存");
                                        recreate();
                                    }
                                }).setNegativeButton("取消", null).show();
                    }
                });
                first[0] = false;
            }
        });
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
