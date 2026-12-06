package com.arsnova.agens;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 包：关于。
 *
 * 设置页最后一节以前也写死在 SettingsActivity 里。现在它是这个包贡献的小节：
 * 版本/设备、API key 状态、审计条数、许可，以及两个可编辑的值（GitHub token、API key）。
 *
 * 两个"表单"用的是契约里的 form()：包只给字段与保存动作，编辑界面由宿主弹。
 */
public final class PkgAbout {

    private PkgAbout() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("about", "关于");
        p.version = "1.0";
        p.sections.add(new AboutSection());
        Kernel.register(p);
    }

    static final class AboutSection implements Kernel.SettingsSection {
        public String id() { return "about"; }
        public String title() { return "关于"; }
        public int order() { return 60; }

        public void fill(Context c, LinearLayout card, final Kernel.Rows r) {
            String ver = "?";
            try {
                ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (Throwable ignored) {}
            r.row("ArsNova Agens " + ver,
                    android.os.Build.MANUFACTURER + " · Android " + android.os.Build.VERSION.RELEASE
                            + " · SDK " + android.os.Build.VERSION.SDK_INT, null);

            final SharedPreferences sp = Prefs.get(c);
            boolean enc = Secret.isEncrypted(sp);
            r.row(enc ? "API key：已加密（Keystore）" : "API key：明文", "长按主界面顶栏可以换厂家与 key", null);

            r.row("审计 " + Policy.Audit.count(c.getFilesDir()) + " 条", "append-only + hash 链", null);

            r.row("许可：非商业使用", "PolyForm Noncommercial 1.0.0 · 商用需授权", null);

            // GitHub token：一个字段
            boolean hasGh = !sp.getString("github_token", "").isEmpty();
            List<Kernel.Field> gh = new ArrayList<>();
            gh.add(new Kernel.Field("github_token", "ghp_… 或 github_pat_…",
                    sp.getString("github_token", ""), true));
            r.form(hasGh ? "GitHub token：已配置" : "GitHub token：未配置",
                    "给 gh / git 用（GH_TOKEN），PR 类技能靠它", "GitHub token", gh,
                    new Kernel.OnFormSave() {
                        @Override public void save(Map<String, String> v) {
                            sp.edit().putString("github_token", v.get("github_token")).apply();
                        }
                    });

            // API key：一个字段（打码由宿主按 secret 处理）
            List<Kernel.Field> key = new ArrayList<>();
            key.add(new Kernel.Field("api_key", "sk-…", Secret.get(sp), true));
            r.form("换 API key", "改完直接生效，不用重开 App", "换 API key", key,
                    new Kernel.OnFormSave() {
                @Override public void save(Map<String, String> v) {
                    String k = v.get("api_key");
                    if (k == null || k.trim().isEmpty()) return;
                    Secret.put(sp, k.trim());
                }
            });
        }
    }
}
