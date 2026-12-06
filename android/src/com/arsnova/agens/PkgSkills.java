package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：技能。
 *
 * 技能是数据（Markdown + 清单），不是工具；它的能力形态是"能查、能读"。
 * 包化之后，技能目录与正文的取用都走服务，与文件/技能开关解耦。
 */
final class PkgSkills {

    private PkgSkills() {}

    static void install(Context c) {
        Kernel.Pkg p = new Kernel.Pkg("skills", "技能");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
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
