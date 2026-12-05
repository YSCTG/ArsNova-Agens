package com.dshnative;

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
        prefs = getSharedPreferences("dshnative", MODE_PRIVATE);
        // 支持从外部直接导入：am start … --es import_src "lodash" 或一个清单 URL
        String direct = getIntent() == null ? null : getIntent().getStringExtra("import_src");
        if (direct != null && !direct.trim().isEmpty()) {
            prefs.edit().putString("market_pending", direct.trim()).apply();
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
                        recreate();
                    }
                })
                .onPositive(new Runnable() {
                    @Override public void run() {
                        AdbCli.setEnabled(SettingsActivity.this, enable.isChecked());
                        toast(AdbCli.connect(SettingsActivity.this, host.getText().toString()));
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
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(11), dp(16), dp(11));
        if (l != null) row.setOnClickListener(l);

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.label_primary));
        row.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setTextColor(getColor(R.color.label_tertiary));
            s.setPadding(0, dp(2), 0, 0);
            row.addView(s);
        }
        parent.addView(row);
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
                "adb shell settings put secure enabled_accessibility_services com.dshnative/com.dshnative.UiAgentService\n"
              + "adb shell settings put secure accessibility_enabled 1";
        DossierDialog.build(this, "开启无障碍", "ACCESSIBILITY",
                msgBody("方法一：点「打开系统设置」→ 无障碍 → 已下载的服务 → DSH Native。\n"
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
        section("模式");
        LinearLayout modeCard = card();
        final Mode cur = Mode.byId(getSharedPreferences("dshnative", MODE_PRIVATE).getString("mode", "standard"));
        actionRow(modeCard, "✓  " + cur.label, "当前模式 · " + cur.hint, null);
        for (Mode m : Mode.ALL) {
            if (m.id.equals(cur.id)) continue;
            divider(modeCard);
            actionRow(modeCard, m.label, m.hint, new View.OnClickListener() {
                @Override public void onClick(View v) { setMode(m); }
            });
        }

        // —— 能力包（内核）：关掉即不存在，和上面那些布尔开关不是一回事 ——
        try {
            Pkgs.installAll();
            java.util.List<Kernel.Pkg> pkgs = Kernel.packages();
            if (!pkgs.isEmpty()) {
                section("能力包 · 关掉即不存在");
                LinearLayout pkgCard = card();
                int shown = 0;
                for (final Kernel.Pkg pk : pkgs) {
                    if (pk.core) continue;                     // 核心包不给开关
                    String src = "dshp".equals(pk.source) ? "插件" : "内置";
                    String sub = src + " · v" + pk.version + " · " + pk.tools.size() + " 个工具"
                            + (pk.requires.isEmpty() ? "" : " · 依赖 " + pk.requires);
                    switchRow(pkgCard, pk.name, sub, Kernel.isOn(this, pk),
                            new CompoundButton.OnCheckedChangeListener() {
                                @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                                    Kernel.setOn(SettingsActivity.this, pk.id, on);
                                    Agent.rebuildActiveTools();
                                    toast(on ? "已启用 · 立即生效" : "已停用 · 工具真的消失了");
                                }
                            });
                    // 包自己的配置项：声明在包里，这里按声明渲染（没有配置的包不会多出假开关）
                    for (final Kernel.Conf cf : pk.config) {
                        final String pkgId = pk.id;
                        // 配置不是布尔值：只放一行可点的文字，不做假开关
                        final android.widget.LinearLayout host = pkgCard;
                        android.widget.TextView cfg = new android.widget.TextView(this);
                        cfg.setText(cf.title + "  ·  " + Kernel.conf(this, pkgId, cf.key));
                        cfg.setTextSize(13);
                        cfg.setPadding(0, 10, 0, 10);
                        cfg.setOnClickListener(new android.view.View.OnClickListener() {
                            @Override public void onClick(android.view.View v) {
                                final android.widget.EditText in = new android.widget.EditText(SettingsActivity.this);
                                in.setText(Kernel.conf(SettingsActivity.this, pkgId, cf.key));
                                in.setSingleLine(true);
                                new AlertDialog.Builder(SettingsActivity.this)
                                        .setTitle(cf.title)
                                        .setView(in)
                                        .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                                            @Override public void onClick(DialogInterface d, int w) {
                                                Kernel.setConf(SettingsActivity.this, pkgId, cf.key,
                                                        in.getText().toString().trim());
                                                toast("已保存 · 立即生效");
                                                recreate();
                                            }
                                        })
                                        .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                            @Override public void onClick(DialogInterface d, int w) {
                                                Kernel.setConf(SettingsActivity.this, pkgId, cf.key, "");
                                                toast("已清空");
                                                recreate();
                                            }
                                        })
                                        .show();
                            }
                        });
                        host.addView(cfg);
                    }
                    if (shown++ > 0) divider(pkgCard);
                }
            }
        } catch (Throwable ignored) {}

        // 插件（内置）
        section("插件 · 内置能力");
        LinearLayout plugCard = card();
        for (int i = 0; i < Plugin.BUILTINS.length; i++) {
            final String[] b = Plugin.BUILTINS[i];
            String sub = "builtin.skills".equals(b[0])
                    ? Skill.all(this).size() + " 个技能 · 一个开关" : b[2];
            switchRow(plugCard, b[1], sub, Plugin.isOn(this, b[0]),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                            Plugin.setOn(SettingsActivity.this, b[0], on);
                            // 开关必须当场生效：之前只在新建会话时读一次，看起来很假
                            Agent.rebuildActiveTools();
                            toast(on ? "已启用 · 立即生效" : "已停用 · 立即生效");
                        }
                    });
            if (i < Plugin.BUILTINS.length - 1) divider(plugCard);
        }

        // 目录缓存超过 10 分钟就悄悄刷一次：
        // 否则用户看到的还是上次抓的目录（我遇到过"仓库里有 5 个、界面显示 3 个"）。
        try {
            long last = prefs.getLong("market_auto_at", 0);
            if (System.currentTimeMillis() - last > 10 * 60 * 1000L
                    && Market.cacheAgeMs(this) > 10 * 60 * 1000L) {
                prefs.edit().putLong("market_auto_at", System.currentTimeMillis()).apply();
                refreshMarket();
            }
        } catch (Throwable ignored) {}

        // 插件（.dshp）
        List<Plugin> ds = Plugin.installed(this);
        // 被拒绝装载的插件：说清楚为什么，不要让作者对着"没出现"猜
        try {
            java.io.File root = Plugin.root(this);
            java.io.File[] dirs = root.listFiles();
            java.util.List<String> badDirs = new java.util.ArrayList<>();
            java.util.Set<String> loaded = new java.util.HashSet<>();
            for (Plugin pl : ds) loaded.add(pl.id);
            if (dirs != null) {
                for (java.io.File d : dirs) {
                    if (!d.isDirectory() || loaded.contains(d.getName())) continue;
                    java.io.File mf = new java.io.File(d, "manifest.json");
                    if (!mf.isFile()) continue;
                    badDirs.add(d.getName());
                }
            }
            if (!badDirs.isEmpty()) {
                section("插件 · 被拒绝装载");
                LinearLayout badCard = card();
                boolean first = true;
                for (final String id : badDirs) {
                    java.io.File d = new java.io.File(root, id);
                    String why = "清单有问题";
                    try {
                        org.json.JSONObject m = new org.json.JSONObject(
                                Plugin.readText(new java.io.File(d, "manifest.json")));
                        java.util.List<PluginLint.Issue> issues = PluginLint.check(d, m);
                        for (PluginLint.Issue is : issues) if (is.fatal) { why = is.toString(); break; }
                    } catch (Throwable e) {
                        why = "manifest.json 读不出来";
                    }
                    switchRow(badCard, id, why, false, null);
                    if (!first) divider(badCard);
                    first = false;
                }
                badCard.setOnClickListener(new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        StringBuilder all = new StringBuilder();
                        java.io.File root = Plugin.root(SettingsActivity.this);
                        java.io.File[] ds2 = root.listFiles();
                        if (ds2 != null) for (java.io.File d : ds2) {
                            java.io.File mf2 = new java.io.File(d, "manifest.json");
                            if (!mf2.isFile()) continue;
                            try {
                                org.json.JSONObject m2 = new org.json.JSONObject(Plugin.readText(mf2));
                                all.append(d.getName()).append('\n')
                                   .append(PluginLint.report(PluginLint.check(d, m2))).append("\n\n");
                            } catch (Throwable ignored) {}
                        }
                        new AlertDialog.Builder(SettingsActivity.this)
                                .setTitle("插件校验报告")
                                .setMessage(all.toString().trim())
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        } catch (Throwable ignored) {}

        section("插件 · 已安装");
        LinearLayout dshpCard = card();

        // 市场装的原生插件：和内置插件一样用开关控制启停；卸载放到长按
        for (final JSONObject np : Market.installedPlugins(this)) {
            final String nid = np.optString("id", "");
            String[] pm = Market.perms(np);
            String permLine = "v" + np.optString("version", "") + " · 市场插件 · "
                    + ("-net".equals(pm[0]) ? "禁联网" : "可联网") + " · "
                    + ("-shell".equals(pm[1]) ? "禁命令" : "可执行命令")
                    + (np.optString("_sha256", "").isEmpty() ? "" : " · 校验 " + np.optString("_sha256", ""));
            switchRow(dshpCard, np.optString("name", nid), permLine,
                    Market.isOn(this, nid),
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                            Market.setOn(SettingsActivity.this, nid, on);
                            Agent.rebuildActiveTools();
                            toast(on ? "已启用 · 立即生效" : "已停用 · 立即生效");
                        }
                    });
            final View nativeRow = dshpCard.getChildAt(dshpCard.getChildCount() - 1);
            final org.json.JSONArray cfgFields = Market.settings(np);
            nativeRow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 有配置项、有钩子、或有审计记录，都值得点开
                    boolean hasCfg = Market.settings(np).length() > 0;
                    boolean hasHooks = pluginHooks(np) > 0;
                    boolean hasAudit = Audit.read(SettingsActivity.this, nid).length() > 0;
                    if (hasCfg || hasHooks || hasAudit) openPluginConfig(np);
                }
            });
            nativeRow.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    DossierDialog dn = DossierDialog.build(SettingsActivity.this,
                            "卸载 " + np.optString("name", nid), "UNINSTALL",
                            msgBody("会删除这个插件的清单与技能，不可恢复。"), "取消", "卸载");
                    dn.onNegative(null);
                    dn.onPositive(new Runnable() {
                        @Override public void run() {
                            Market.uninstall(SettingsActivity.this, nid);
                            toast("已卸载");
                            recreate();
                        }
                    });
                    dn.show();
                    return true;
                }
            });
            divider(dshpCard);
        }
        if (ds.isEmpty()) {
            actionRow(dshpCard, "还没有 .dshp 插件", "插件 = manifest.json + tools/*.json；长按可卸载", null);
        } else {
            for (int i = 0; i < ds.size(); i++) {
                final Plugin p = ds.get(i);
                LinearLayout row = switchRow(dshpCard, p.name, p.id + " · " + p.summary(),
                        Plugin.isOn(this, "dshp:" + p.id),
                        new CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                                Plugin.setOn(SettingsActivity.this, "dshp:" + p.id, on);
                            }
                        });
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        DossierDialog dl = DossierDialog.build(SettingsActivity.this,
                                "卸载 " + p.name + " ?", "UNINSTALL",
                                msgBody("插件文件会从 plugins/ 里删掉。"), "取消", "卸载");
                        dl.onNegative(null);
                        dl.onPositive(new Runnable() {
                            @Override public void run() {
                                Plugin.uninstall(SettingsActivity.this, p.id);
                                toast("已卸载，开新会话生效");
                                build();
                            }
                        });
                        dl.show();
                        return true;
                    }
                });
                if (i < ds.size() - 1) divider(dshpCard);
            }
        }
        LinearLayout addCard = card();
        actionRow(addCard, "重载插件", "改完插件文件不用重启 App，点这里重扫并刷新界面",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int n = Plugin.reload(SettingsActivity.this);
                        toast("已重载 " + n + " 个插件");
                        build();
                    }
                });
        divider(addCard);
        actionRow(addCard, "装示例 .dshp", "写一个能跑的完整例子到 plugins/；长按已有插件可卸载", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String err = Plugin.installSample(SettingsActivity.this);
                toast(err == null ? "已装，开新会话生效" : err);
                build();
            }
        });

        // Python 包索引（给 py_install 装依赖用）
        section("Python 包索引");
        LinearLayout indexCard = card();
        String idxNow = getSharedPreferences("dshnative", MODE_PRIVATE)
                .getString("py_index", PyDeps.DEFAULT_INDEX);
        actionRow(indexCard, idxNow, "py_install 从这里找纯 Python 轮子（点按更换）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        final String[][] choices = {
                                {"PyPI（官方）", PyDeps.DEFAULT_INDEX},
                                {"清华镜像", "https://pypi.tuna.tsinghua.edu.cn/simple"},
                                {"阿里云镜像", "https://mirrors.aliyun.com/pypi/simple"},
                                {"恢复默认", PyDeps.DEFAULT_INDEX},
                        };
                        String[] labels = new String[choices.length];
                        for (int i = 0; i < choices.length; i++) labels[i] = choices[i][0];
                        android.content.DialogInterface.OnClickListener pyl =
                                new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                getSharedPreferences("dshnative", MODE_PRIVATE).edit()
                                        .putString("py_index", choices[which][1]).apply();
                                toast("已设为 " + choices[which][0]);
                                build();
                            }
                        };
                        final DossierDialog[] pyref = new DossierDialog[1];
                        pyref[0] = DossierDialog.build(SettingsActivity.this, "Python 包索引", "PIP INDEX",
                                dlgMenu(labels, pyl, pyref), "取消", null);
                        pyref[0].onNegative(null);
                        pyref[0].show();
                    }
                });

        // MCP
        section("MCP");
        LinearLayout mcpCard = card();
        List<Mcp.Server> ms = Mcp.servers(this);
        if (ms.isEmpty()) {
            actionRow(mcpCard, "还没有 server", "支持 HTTP 传输的 MCP server", null);
        } else {
            for (int i = 0; i < ms.size(); i++) {
                final Mcp.Server s = ms.get(i);
                switchRow(mcpCard, s.name, s.isStdio() ? ("命令：" + s.command) : s.url, s.enabled,
                        new CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                                Mcp.setEnabled(SettingsActivity.this, s.name, on);
                            }
                        });
                if (i < ms.size() - 1) divider(mcpCard);
            }
        }
        if (showMcpForm) {
            LinearLayout f = card();
            fA = field(f, "名字，如 studio", false, false);
            fB = field(f, "http://host:port/mcp 或本地命令 sh mcp.sh", false, false);
            formButtons(f, "添加", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String n = fA.getText().toString().trim();
                    String u = fB.getText().toString().trim();
                    if (n.isEmpty() || u.isEmpty()) { toast("名字和目标都要填"); return; }
                    // 像 URL 走 HTTP，否则当本地命令（stdio）：两种完全不同的传输
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        Mcp.add(SettingsActivity.this, n, u);
                    } else {
                        Mcp.addCommand(SettingsActivity.this, n, u);
                    }
                    showMcpForm = false;
                    build();
                }
            }, new Runnable() { @Override public void run() { showMcpForm = false; build(); } });
        } else {
            LinearLayout mcpAdd = card();
            actionRow(mcpAdd, "添加 MCP server", "名字 + URL（HTTP）或本地命令（stdio）",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { askMcp(); }
                    });
        }

        // 定时
        section("环境");
        LinearLayout envCard = card();
        envRow(envCard, UiAgentService.isReady(), "无障碍服务",
                UiAgentService.isReady() ? "已连接" : "未连接：音量键坏了就用 adb（点这里看命令）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { a11yHelp(); }
                });
        divider(envCard);
        envRow(envCard, Compat.allFilesGranted(this), "所有文件访问",
                Compat.allFilesGranted(this) ? "已授权" : "只能读写 App 自己的工作区",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openAllFiles(SettingsActivity.this); }
                });
        divider(envCard);
        envRow(envCard, Compat.batteryIgnored(this), "电池优化白名单",
                (Compat.batteryIgnored(this) ? "已白名单" : "锁屏久了可能被回收")
                        + " · 华为/小米还需允许「自启动」「后台运行」",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openBattery(SettingsActivity.this); }
                });
        divider(envCard);
        envRow(envCard, Compat.notificationsOn(this), "通知权限",
                Compat.notificationsOn(this) ? "可以发通知" : "未开启",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openNotifications(SettingsActivity.this); }
                });
        divider(envCard);
        boolean canApps = EnvSetup.canListApps(this);
        envRow(envCard, canApps, "读取已安装应用目录",
                canApps ? ("已可读取（" + EnvSetup.visibleApps(this) + " 个应用）")
                        : "系统限制，只能看到少数应用",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            startActivity(EnvSetup.intentFor(SettingsActivity.this, EnvSetup.APPS));
                        } catch (Exception e) { toast("打不开应用详情：" + e.getMessage()); }
                    }
                });
        divider(envCard);
        envRow(envCard, Screen.ready(), "截屏授权",
                Screen.ready() ? "已授权（重启 App 后要重新授权）" : "未授权：agent 不能看屏幕",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        android.content.Intent i = Screen.consentIntent(SettingsActivity.this);
                        if (i == null) { toast("这台设备不支持"); return; }
                        try { startActivityForResult(i, Screen.REQ_CONSENT); }
                        catch (Exception e) { toast("打不开授权页：" + e.getMessage()); }
                    }
                });
        divider(envCard);
        boolean canInst = false, canOver = false;
        try {
            canInst = android.os.Build.VERSION.SDK_INT < 26
                    || getPackageManager().canRequestPackageInstalls();
        } catch (Throwable ignored) {}
        try { canOver = android.provider.Settings.canDrawOverlays(this); } catch (Throwable ignored) {}

        // 包可见性：Android 11+ 没声明 QUERY_ALL_PACKAGES 就只能看到寥寥几个应用
        boolean canQuery = true;
        try { canQuery = getPackageManager().queryIntentActivities(
                new android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0).size() > 3;
        } catch (Throwable ignored) {}
        envRow(envCard, canQuery, "读取已安装应用列表",
                canQuery ? "可以列出所有应用" : "只能看到很少几个：需要 QUERY_ALL_PACKAGES",
                null);
        divider(envCard);

        envRow(envCard, canInst, "应用内安装其他应用",
                canInst ? "已允许" : "未允许：agent 装不了自己编译的 APK",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            startActivity(new android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) { toast("打不开设置页：" + e.getMessage()); }
                    }
                });
        divider(envCard);
        envRow(envCard, canOver, "后台弹窗（悬浮窗）",
                canOver ? "已允许" : "未允许：后台只能发通知，弹不出确认框",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            startActivity(new android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) { toast("打不开设置页：" + e.getMessage()); }
                    }
                });

        divider(envCard);
        divider(envCard);
        String token = MainActivity.extToken(this);
        actionRow(envCard, "外部指令令牌",
                "adb / 其他 App 投递 prompt 时必须带这个：" + token + "（点复制）",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String t = MainActivity.extToken(SettingsActivity.this);
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(
                                android.content.ClipData.newPlainText("token", t));
                        toast("令牌已复制");
                    }
                });
        divider(envCard);
        boolean extOpen = getSharedPreferences("dshnative", MODE_PRIVATE)
                .getBoolean("ext_prompt_open", false);
        envRow(envCard, !extOpen, "外部指令需要令牌",
                extOpen ? "已关闭校验：任何 App 都能驱动 agent（不安全）"
                        : "已开启校验：无令牌的外部指令会被拒绝",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        boolean now = getSharedPreferences("dshnative", MODE_PRIVATE)
                                .getBoolean("ext_prompt_open", false);
                        getSharedPreferences("dshnative", MODE_PRIVATE).edit()
                                .putBoolean("ext_prompt_open", !now).apply();
                        toast(now ? "已开启令牌校验" : "已关闭令牌校验（自动化用，注意风险）");
                        build();
                    }
                });

        actionRow(envCard, "诊断信息（最近调用/失败）",
                "看最近 30 条工具调用记录，排查\"为什么没生效\"", new View.OnClickListener() {
                    @Override public void onClick(View v) { showDiag(); }
                });

        actionRow(envCard, "导出数据（换包名/换机用）",
                "把会话、插件、偏好和 API key 写到工作区的 .migrate 目录", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        toast(Migrate.export(SettingsActivity.this));
                    }
                });
        divider(envCard);
        actionRow(envCard, "Android shell（adb）", AdbCli.status(this),
                new View.OnClickListener() {
            @Override public void onClick(View v) { adbDialog(); }
        });
        divider(envCard);
        actionRow(envCard, "自启动 / 后台管理", "各家 ROM 不一样，点开自己确认", new View.OnClickListener() {
            @Override public void onClick(View v) { Compat.openAutostart(SettingsActivity.this); }
        });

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
        if (extCount > 0) {
            section("扩展与工具");
            final LinearLayout extCard = card();
            ExtRenderer.render(this, extCard, Ext.SETTINGS,
                    new ExtRenderer.RowFactory() {
                        @Override public void make(LinearLayout parent, String label,
                                                   String sub, View.OnClickListener click) {
                            actionRow(parent, label, sub, click);
                        }
                    }, true);   // 卡片内的行之间要有分隔线
        }

        section("关于");
        LinearLayout aboutCard = card();
        actionRow(aboutCard, "DSH Native " + versionName(),
                Build.MANUFACTURER + " · Android " + Build.VERSION.RELEASE + " · SDK " + Build.VERSION.SDK_INT, null);
        divider(aboutCard);
        boolean enc = Secret.isEncrypted(getSharedPreferences("dshnative", MODE_PRIVATE));
        actionRow(aboutCard, enc ? "API key：已加密（Keystore）" : "API key：明文", "长按主界面顶栏可以更换", null);
        divider(aboutCard);
        actionRow(aboutCard, "审计 " + Policy.Audit.count(getFilesDir()) + " 条", "append-only + hash 链", null);
        divider(aboutCard);
        actionRow(aboutCard, "许可：非商业使用",
                "PolyForm Noncommercial 1.0.0 · 商用需授权", null);
        divider(aboutCard);
        if (showGhForm) {
            LinearLayout f = card();
            final android.content.SharedPreferences sp2 = getSharedPreferences("dshnative", MODE_PRIVATE);
            fA = field(f, "ghp_… 或 github_pat_…", false, false);
            fA.setText(sp2.getString("github_token", ""));
            formButtons(f, "保存", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    sp2.edit().putString("github_token", fA.getText().toString().trim()).apply();
                    toast("已保存，git/gh 立刻可用");
                    showGhForm = false;
                    build();
                }
            }, new Runnable() { @Override public void run() { showGhForm = false; build(); } });
        } else {
            boolean has = !getSharedPreferences("dshnative", MODE_PRIVATE).getString("github_token", "").isEmpty();
            actionRow(aboutCard, has ? "GitHub token：已配置" : "GitHub token：未配置",
                    "给 gh / git 用（GH_TOKEN），PR 类技能靠它", new View.OnClickListener() {
                        @Override public void onClick(View v) { showGhForm = true; build(); }
                    });
        }
        divider(aboutCard);
        if (showKeyForm) {
            LinearLayout f = card();
            final android.content.SharedPreferences sp = getSharedPreferences("dshnative", MODE_PRIVATE);
            fA = field(f, "sk-…", false, false);
            fA.setText(Secret.get(sp));
            // 默认打码：这个页面经常被截图（发教程、求助），明文 key 等于泄露
            fA.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
            TextView howTo = new TextView(this);
            howTo.setText("还没有 key？点这里看怎么获取 →");
            howTo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            howTo.setTextColor(getColor(R.color.accent));
            howTo.setPadding(0, dp(3), 0, dp(6));
            howTo.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { KeyHelp.show(SettingsActivity.this); }
            });
            f.addView(howTo);

            final TextView toggle = new TextView(this);
            toggle.setText("显示 key");
            toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            toggle.setTextColor(getColor(R.color.label_secondary));
            toggle.setPadding(0, 0, 0, dp(6));
            toggle.setOnClickListener(new View.OnClickListener() {
                boolean shown;
                @Override public void onClick(View v) {
                    shown = !shown;
                    fA.setTransformationMethod(shown ? null
                            : android.text.method.PasswordTransformationMethod.getInstance());
                    toggle.setText(shown ? "隐藏 key" : "显示 key");
                }
            });
            f.addView(toggle);
            fB = field(f, "base URL（留空用官方地址）", false, false);
            fB.setText(sp.getString("base_url", ""));
            formButtons(f, "保存", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Secret.put(sp, fA.getText().toString().trim());
                    sp.edit().putString("base_url", fB.getText().toString().trim()).apply();
                    toast("已保存");
                    showKeyForm = false;
                    build();
                }
            }, new Runnable() { @Override public void run() { showKeyForm = false; build(); } });
        } else {
            actionRow(aboutCard, "换 API key", "改完直接生效，不用重开 App", new View.OnClickListener() {
                @Override public void onClick(View v) { showKeyForm = true; build(); }
            });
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
        getSharedPreferences("dshnative", MODE_PRIVATE).edit().putString("mode", m.id).apply();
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
    static void rebuildToolsQuietly() {
        try { Agent.rebuildActiveTools(); } catch (Throwable ignored) {}
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
