package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/**
 * 服务包：会话存储。
 *
 * 实现就是 `Session` 那套（JSONL + 索引文件），这里只是把它包成服务。
 * 将来要换存储（sqlite、加密、云同步）时，换一个 `Store` 实现 + 换这个包就行。
 */
public final class PkgStore {

    private PkgStore() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("store", "会话存储");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.services.add(new Kernel.Service("store", new Impl(c)));
        Kernel.register(p);
    }

    /** 默认实现：落到 Session 的文件里。 */
    static final class Impl implements Store {
        private final Context app;

        Impl(Context c) { this.app = c.getApplicationContext(); }

        public JSONArray load(String id) { return Session.load(app, id); }
        public void append(String id, JSONObject m) { Session.append(app, id, m); }
        public void saveAll(String id, JSONArray all) { Session.saveAll(app, id, all); }
        public void replaceLast(String id, JSONObject m) { Session.replaceLast(app, id, m); }
        public void touch(Session s) { Session.touch(app, s); }
        public int count(String id) { return Session.count(app, id); }
        public String lastRole(String id) { return Session.lastRole(app, id); }
        public File body(String id) { return Session.body(app, id); }
    }
}
