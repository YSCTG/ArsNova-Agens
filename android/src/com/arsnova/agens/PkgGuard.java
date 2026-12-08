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
        public int order() { return 12; }

        public void fill(final Context c, android.widget.LinearLayout card, final Kernel.Rows r) {
            final String mode = Policy.mode(c);
            final String[][] ALL = {
                    {"审批模式", "需授权的操作都弹窗 · 最安全，一个任务可能停很多次", Policy.MODE_APPROVE},
                    {"常规模式", "只有危险操作弹窗 · 默认", Policy.MODE_NORMAL},
                    {"自动模式", "除极危操作（装/跑别人代码、卸载、改系统）以外不弹窗", Policy.MODE_AUTO},
            };
            // 当前那条打勾排最前，和「模式」那一节同样的语法
            for (String[] m : ALL) {
                if (m[2].equals(mode)) {
                    r.row("\u2713  " + m[0], "当前 · " + m[1], null);
                }
            }
            for (String[] m : ALL) {
                if (m[2].equals(mode)) continue;
                final String target = m[2];
                r.row(m[0], m[1], new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (Policy.MODE_AUTO.equals(target)) {
                            final DossierDialog[] holder = new DossierDialog[1];
                            View body = warnBody(c, "自动模式下：", new String[]{
                                    "跑命令、写文件、点界面、截屏都不再询问",
                                    "插件与钩子一旦启用就直接运行",
                                    "仍然会拦：装/跑别人的代码、卸载应用、改系统设置",
                                    "仍然会拦：路径越界、未登记的工具（这些不受模式影响）",
                                    "唯一的兜底是审计日志和 git 版本",
                            });
                            DossierDialog d = DossierDialog.build(c, "确定要自动模式吗？", "RISK", body,
                                    "取消", "我知道风险");
                            d.onPositive(new Runnable() {
                                @Override public void run() {
                                    Policy.setMode(c, target);
                                    holder[0].dismiss();
                                    ((android.app.Activity) c).recreate();
                                }
                            });
                            d.onNegative(new Runnable() {
                                @Override public void run() { holder[0].dismiss(); }
                            });
                            holder[0] = d;
                            d.show();
                        } else {
                            Policy.setMode(c, target);
                            ((android.app.Activity) c).recreate();
                        }
                    }
                });
            }

            // 有授权时才出现（没授权时这一节就只有三行）
            final org.json.JSONArray gs = Policy.grants(c);
            if (gs.length() > 0) {
                r.row("清除已授权范围（" + gs.length() + " 条）",
                        "撤销后同类操作会重新询问", new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                Policy.clearGrants(c);
                                ((android.app.Activity) c).recreate();
                            }
                        });
            }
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
