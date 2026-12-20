package com.arsnova.agens;

import android.content.Context;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.List;

/**
 * 包：插件管理界面。
 *
 * 设置页的「插件」整节以前写死在 SettingsActivity（约 140 行）。现在它是这个包贡献的小节：
 * 有哪些行、什么顺序、点开做什么，都由这里决定；长什么样仍由宿主的 Rows 渲染。
 *
 * 顺序是 20——排在「模式」(10) 之后、「Python 索引」(30) 之前，和原来的版面一致。
 */
public final class PkgPlugins {

    private PkgPlugins() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("pluginsui", "插件管理界面");
        p.version = "1.0";
        p.sections.add(new PluginsSection());
        Kernel.register(p);
    }

    static final class PluginsSection implements Kernel.SettingsSection {
        public String id() { return "plugins"; }
        public String title() { return "插件"; }
        public int order() { return 20; }

        public void fill(Context c, LinearLayout card, final Kernel.Rows r) {
            final SettingsActivity a = (SettingsActivity) c;

            // 1) 能力包（内置 + 外置插件，凡声明了 label 的都在这里）
            java.util.List<Kernel.Pkg> shown = new java.util.ArrayList<>();
            for (Kernel.Pkg pk : Kernel.packages()) {
                if (pk.label != null && !pk.core) shown.add(pk);
            }
            for (int i = 0; i < shown.size(); i++) {
                final Kernel.Pkg pk = shown.get(i);
                View krow = r.toggle(pk.label, pk.hint == null ? pk.name : pk.hint, Kernel.isOn(c, pk),
                        new CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                                if (on && pk.id.startsWith("dsh:")) {
                                    // 外部 Node 插件：打开开关前必须让人看清风险
                                    a.confirmDshPub(pk.id, pk.name, b);
                                    return;
                                }
                                Kernel.setOn(c, pk.id, on);
                                Agent.rebuildActiveTools();
                                a.toastPub(on ? "已启用 · 立即生效" : "已停用 · 立即生效");
                            }
                        });
                // 插件也注册成内核包了，所以长按卸载要挂在这一行上；以前那段是死代码。
                if (krow != null && pk.id.startsWith("dsh:")) {
                    final String did = pk.id.substring(4);
                    krow.setOnLongClickListener(new android.view.View.OnLongClickListener() {
                        @Override public boolean onLongClick(android.view.View v) {
                            DossierDialog d = DossierDialog.build(a,
                                    "卸载 DSH 插件？", "REMOVE PLUGIN",
                                    a.msgBodyPub("会删掉 " + did + " 的目录，并注销它注册的工具。\n"
                                            + "这个动作不可撤销，需要时重新安装即可。"),
                                    "取消", "卸载");
                            d.onPositive(new Runnable() {
                                @Override public void run() {
                                    String r = DshBridge.remove(c, did);
                                    a.toastPub(r == null ? "能力包没装载，删不了" : r);
                                    try { ((android.app.Activity) a).recreate(); } catch (Throwable ignored) {}
                                }
                            });
                            d.show();
                            return true;
                        }
                    });
                }
                if (krow != null && pk.id.startsWith("anp:")) {
                    final String pid = pk.id.substring(4);
                    krow.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(View v) {
                            for (Plugin pl : Plugin.installed(c)) {
                                if (pl.id.equals(pid)) { a.confirmUninstallDshpPub(pl); return true; }
                            }
                            return false;
                        }
                    });
                }
            }

            // 2) 市场装的插件：开关启停，点开配置，长按卸载
            boolean firstExtra = true;
            for (final JSONObject np : Market.installedPlugins(c)) {
                final String nid = np.optString("id", "");
                String[] pm = Market.perms(np);
                String mcpNote = "";
                try {
                    String ms = PluginHooks.mcpScriptOf(np);
                    if (!ms.isEmpty() && !PluginHooks.marketConsented(c, nid, ms)) {
                        mcpNote = " · MCP 脚本待启用确认（关开一次开关以允许）";
                    }
                } catch (Throwable ignored) {}
                String sub = "v" + np.optString("version", "") + " · 市场插件 · "
                        + ("-net".equals(pm[0]) ? "禁联网" : "可联网") + " · "
                        + ("-shell".equals(pm[1]) ? "禁命令" : "可执行命令")
                        + (np.optString("_sha256", "").isEmpty() ? "" : " · 校验 " + np.optString("_sha256", ""))
                        + mcpNote;
                r.divider();
                View row = r.toggle(np.optString("name", nid), sub, Market.isOn(c, nid),
                        new CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                                Market.setOn(c, nid, on);
                                if (on) {
                                    // 启用 = 同意它带来的钩子在这台机器上运行。
                                    // 脚本以后变了，哈希对不上，钩子会自动停用。
                                    int hn = PluginHooks.recordMarketConsent(c, nid, np);
                                    if (hn > 0) a.toastPub("已允许 " + hn + " 个脚本（钩子 / MCP）");
                                }
                                Agent.rebuildActiveTools();
                                a.toastPub(on ? "已启用 · 立即生效" : "已停用 · 立即生效");
                            }
                        });
                if (row != null) {
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            boolean hasCfg = Market.settings(np).length() > 0;
                            boolean hasHooks = a.pluginHooksPub(np) > 0;
                            boolean hasAudit = Audit.read(c, nid).length() > 0;
                            if (hasCfg || hasHooks || hasAudit) a.openPluginConfigPub(np);
                        }
                    });
                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(View v) {
                            a.confirmUninstallPub(np, nid, np.optString("name", nid));
                            return true;
                        }
                    });
                }
            }

            // 3) .anp 插件（已经作为内核包出现过的跳过，避免重复一行）
            List<Plugin> ds = Plugin.installed(c);
            if (ds.isEmpty() && Market.installedPlugins(c).isEmpty()) {
                } else {
                for (final Plugin p : ds) {
                    Kernel.Pkg kp = Kernel.pkg("anp:" + p.id);
                    if (kp != null && kp.label != null) continue;
                    r.divider();
                    View row = r.toggle(p.name, p.id + " · " + p.summary(),
                            Plugin.isOn(c, "anp:" + p.id),
                            new CompoundButton.OnCheckedChangeListener() {
                                @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                                    Plugin.setOn(c, "anp:" + p.id, on);
                                }
                            });
                    if (row != null) {
                        row.setOnLongClickListener(new View.OnLongClickListener() {
                            @Override public boolean onLongClick(View v) {
                                a.confirmUninstallDshpPub(p);
                                return true;
                            }
                        });
                    }
                }
            }

            // 3.6) 外部脚本：原样执行，但必须先同意（同意带脚本 hash，升级后自动失效）
            boolean anyScripts = false;
            for (final Plugin sp : Plugin.installed(c)) {
                final org.json.JSONArray sc = sp.manifest.optJSONArray("scripts");
                if (sc == null || sc.length() == 0) continue;
                anyScripts = true;
                final boolean ok = PluginHooks.consented(c, sp);
                String stored = Prefs.get(c).getString(PluginHooks.CONSENT_PREFIX + sp.id, "");
                String state = ok ? "已开启 · 原样运行"
                        : (stored.isEmpty() ? "关闭" : "**同意已失效**（插件升级过，脚本变了）");
                org.json.JSONArray hk = sp.manifest.optJSONArray("hooks");
                String sub = sc.length() + " 个脚本"
                        + (hk == null || hk.length() == 0 ? "" : " · " + hk.length() + " 条钩子")
                        + " · " + state;
                r.divider();
                android.view.View erow = r.toggle("执行外部代码 · " + sp.name,
                        sub, ok,
                        new CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(CompoundButton btn, boolean on) {
                                if (on) a.confirmExecPub(sp, btn);
                                else { PluginHooks.revoke(c, sp); a.toastPub("已关闭外部代码执行"); }
                            }
                        });
            }
            if (anyScripts) {
                r.divider();
                r.row("全部关闭外部执行", "把已同意的插件统统收回（可撤销是底线）",
                        new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                for (Plugin sp : Plugin.installed(c)) {
                                    if (PluginHooks.consented(c, sp)) PluginHooks.revoke(c, sp);
                                }
                                a.toastPub("已全部关闭");
                                a.recreate();
                            }
                        });
            }

            // 3.5) 界面插件（原生 uiplug / 独立进程 rplug）：点按删除
            for (final String[] u : UiPlugins.installed(c)) {
                r.divider();
                r.row("✕ 删除 · " + u[1], "界面插件 · " + u[0] + "（点按卸载）",
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { a.confirmUninstallUiPub(u[0], u[1], false); }
                        });
            }
            for (final String[] u : RemoteUi.list(c)) {
                r.divider();
                r.row("✕ 删除 · " + u[1], "隔离进程插件 · " + u[0] + "（点按卸载）",
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { a.confirmUninstallUiPub(u[0], u[1], true); }
                        });
            }

            // 4) 重载与示例
            r.divider();
            r.row("重载插件", "改完插件文件不用重启 App，点这里重扫并刷新界面",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            int n = a.reloadPluginsPub();
                            a.toastPub("已重载 " + n + " 个插件");
                            a.rebuildUi();
                        }
                    });
        }
    }
}
