package com.arsnova.agens;

import android.content.Context;
import android.view.View;

/**
 * 包：权限模式。
 *
 * 只有两档，用户自己选：
 *   自动化 —— 默认放行，跑任务不打断
 *   全审批 —— 危险操作每次弹窗
 *
 * 选"自动化"时会明确提示风险再让你确认 —— 不把风险藏在默认值里。
 */
public final class PkgGuard {

    private PkgGuard() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("guard", "权限模式");
        p.version = "1.0";
        p.label = "权限模式";
        p.hint = "自动化（不打扰）或全审批（危险操作弹窗）";
        p.sections.add(new ModeSection());
        Kernel.register(p);
    }

    static final class ModeSection implements Kernel.SettingsSection {
        public String id() { return "perms"; }
        public String title() { return "权限"; }
        public int order() { return 16; }

        public void fill(final Context c, android.widget.LinearLayout card, final Kernel.Rows r) {
            final boolean auto = Policy.autoMode(c);

            // 用两行独立按钮，不用 r.choose：choose 选中后会立刻 recreate()，
            // 我们想弹的风险提示会被一起销毁（实测过，弹窗一闪都没有）。
            r.row("自动化 · 默认放行" + (auto ? "   ● 当前" : ""),
                    "任何操作都直接执行，不询问", new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (Policy.autoMode(c)) return;
                            final DossierDialog[] holder = new DossierDialog[1];
                            View body = warnBody(c, "自动化模式下：", new String[]{
                                    "模型可以不经询问执行命令、改文件、装应用、点界面",
                                    "插件与钩子一旦启用就直接运行，不再逐次确认",
                                    "被提示注入的网页内容，可能借模型的手真的动到东西",
                                    "唯一的兜底是审计日志和 git 版本",
                            });
                            DossierDialog d = DossierDialog.build(c, "确定要自动化吗？", "RISK", body,
                                    "取消", "我知道风险");
                            d.onPositive(new Runnable() {
                                @Override public void run() {
                                    Policy.setMode(c, Policy.MODE_AUTO);
                                    holder[0].dismiss();
                                    ((android.app.Activity) c).recreate();
                                }
                            });
                            d.onNegative(new Runnable() {
                                @Override public void run() { holder[0].dismiss(); }
                            });
                            holder[0] = d;
                            d.show();
                        }
                    });

            r.row("全审批 · 危险操作弹窗" + (!auto ? "   ● 当前" : ""),
                    "写文件 / 跑命令 / 装应用 / 点界面 / 截屏，每次询问", new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!Policy.autoMode(c)) return;
                            Policy.setMode(c, Policy.MODE_APPROVE);
                            ((android.app.Activity) c).recreate();
                        }
                    });

            r.row("这两档干什么",
                    "自动化 = 不打断你，但模型和被注入的内容都能直接动手；"
                            + "全审批 = 安全，但一个任务可能停好几次。没有'智能判断'那一档。",
                    null);
        }

        /** 风险清单（一段带圆点的文本）。 */
        static View warnBody(Context c, String head, String[] items) {
            android.widget.LinearLayout box = new android.widget.LinearLayout(c);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);

            android.widget.TextView t = new android.widget.TextView(c);
            t.setText(head);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            t.setTextColor(Skin.ui(c).labelPrimary());
            box.addView(t);

            StringBuilder sb = new StringBuilder();
            for (String s : items) sb.append("· ").append(s).append('\n');
            android.widget.TextView b = new android.widget.TextView(c);
            b.setText(sb.toString().trim());
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
            b.setTextColor(Skin.ui(c).labelSecondary());
            b.setPadding(0, (int) (8 * c.getResources().getDisplayMetrics().density), 0, 0);
            box.addView(b);
            return box;
        }
    }
}
