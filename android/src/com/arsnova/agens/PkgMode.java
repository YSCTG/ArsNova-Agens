package com.arsnova.agens;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

/**
 * 包：模式与软件源。
 *
 * 设置页开头的「模式」和「Python 包索引」两节，以前写死在 SettingsActivity。
 * 现在它们由这个包描述：模式是一串可点的行（当前项带 ✓），包索引是一行"从几个镜像里选"。
 *
 * 这个包没有工具、没有服务，只贡献界面，所以不设 label。
 */
public final class PkgMode {

    private PkgMode() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("modesel", "模式与软件源");
        p.version = "1.0";
        p.sections.add(new ModeSection());
        p.sections.add(new PyIndexSection());
        Kernel.register(p);
    }

    static final class ModeSection implements Kernel.SettingsSection {
        public String id() { return "mode"; }
        public String title() { return "模式"; }
        public int order() { return 10; }

        public void fill(final Context c, LinearLayout card, final Kernel.Rows r) {
            final SettingsActivity a = (SettingsActivity) c;
            String stored = Prefs.get(c).getString("mode", "cordis");
            final Mode cur = Mode.byId(stored);
            if (!cur.id.equals(stored)) {
                // 旧版存过 ptc / minimal，这两种已经删了：顺手把偏好改写成回落后的值
                Prefs.get(c).edit().putString("mode", cur.id).apply();
            }
            r.row("✓  " + cur.label, "当前模式 · " + cur.hint, null);
            for (final Mode m : Mode.ALL) {
                if (m.id.equals(cur.id)) continue;
                r.row(m.label, m.hint, new View.OnClickListener() {
                    @Override public void onClick(View v) { a.setModePub(m); }
                });
            }
        }
    }

    static final class PyIndexSection implements Kernel.SettingsSection {
        public String id() { return "pyindex"; }
        public String title() { return "Python 包索引"; }
        public int order() { return 30; }

        public void fill(final Context c, LinearLayout card, final Kernel.Rows r) {
            final String now = Prefs.get(c).getString("py_index", PyDeps.DEFAULT_INDEX);
            final String[] labels = {"PyPI（官方）", "清华镜像", "阿里云镜像", "恢复默认"};
            final String[] urls = {
                    PyDeps.DEFAULT_INDEX,
                    "https://pypi.tuna.tsinghua.edu.cn/simple",
                    "https://mirrors.aliyun.com/pypi/simple",
                    PyDeps.DEFAULT_INDEX
            };
            r.choose(now, "py_install 从这里找纯 Python 轮子（点按更换）", labels,
                    new Kernel.OnPick() {
                        @Override public void pick(int i) {
                            Prefs.get(c).edit().putString("py_index", urls[i]).apply();
                        }
                    });
        }
    }
}
