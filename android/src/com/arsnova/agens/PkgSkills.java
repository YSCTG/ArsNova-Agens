package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：技能。
 *
 * 技能是数据（Markdown + 清单），不是工具；它的能力形态是"能查、能读"。
 * 包化之后，技能目录与正文的取用都走服务，与文件/技能开关解耦。
 */
public final class PkgSkills {

    private PkgSkills() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("skills", "技能");
        p.version = "1.1";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        // 哪些技能进常驻目录：这是技能包自己的设置，不是宿主里的常量。
        // 留空 = 用 Skill 里的内置默认（11 条长流程 + 3 个 Office 模板）。
        p.config.add(new Kernel.Conf("active", "string",
                "常驻目录里的技能 id（逗号分隔；留空 = 内置默认）",
                "ds-plan-loop,ds-verify-loop,ds-review-loop,ds-unstick,ds-lessons,"
                        + "ds-jury,ds-tdd,ds-swarm,office-weekly,office-retro,office-proposal,anp-plugin"));
        p.services.add(new Kernel.Service("skills", new Impl(c)));
        Kernel.register(p);
    }

    static final class Impl implements Skills {
        private final Context app;
        Impl(Context c) { this.app = c.getApplicationContext(); }

        public String catalog() { return Skill.catalog(app); }

        public String body(String id) {
            Skill.S s = Skill.byId(app, id);
            return s == null ? null : (s.body == null ? "" : s.body);
        }
    }
}
