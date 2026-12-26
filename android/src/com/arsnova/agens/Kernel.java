package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件内核：把「能力」从代码里拆出来，统一注册。
 *
 * 目标对齐电脑版 DSH 的 Cordis 组合模型：每个能力是一个包（内置包也是包），
 * 有自己的 id、版本、依赖、配置 schema 和生命周期；关掉一个包 = 它的工具真的不存在。
 *
 * 和旧的 `Plugin` 什么关系：
 *   Plugin  = 外部 .anp 插件的**装载器**（声明式 + python 逃生舱）
 *   Kernel  = 所有能力（内置 + 外部）的**注册表与生命周期**
 * 外部插件以后也往 Kernel 里注册工具，两者最终收敛成一套。
 *
 * 现在的迁移进度写在 {@link #MIGRATED} 里，没迁移完的工具仍走 Agent 里的旧分发。
 */
public final class Kernel {

    private Kernel() {}

    /**
     * 子代理服务。
     *
     * 这是"能力包需要宿主提供什么"里最难的一块：创建子代理要碰会话、模型、额度，
     * 它天生属于宿主。所以不搬实现，只搬**接口**——包说"给我起一个子代理"，
     * 宿主自己决定怎么起。
     *
     * 设计上刻意保持同步：`spawn` 阻塞到子代理跑完并返回结果。
     * 异步句柄（id + 轮询 + 状态机）现在没有真实需求，先不发明。
     */
    public interface AgentService {
        /** 跑一个子代理，直到它给出结论。model 为空则用默认模型。 */
        String spawn(String task, String model);
        /** 同一件事做 N 轮（每轮基于上一轮的结论改进）。 */
        String loop(String instruction, int rounds);
        /** 起一个团队成员（有名字、可被 send / collect）。 */
        String spawnMember(String name, String task);
        /** JS 脚本编排（workflow_script）。 */
        String workflowScript(String code, int maxRounds);
        /** 声明式编排（workflow）：tasks 串行，或 stages × items 流水线。 */
        String workflow(org.json.JSONObject spec);
    }

    /** 工具的运行上下文：包只能通过这些钩子碰宿主，不直接依赖 Agent。 */
    public interface Ctx {
        Context app();
        File workspace();
        /** 通知界面"正在调用某工具"。 */
        void onTool(String name, String detail);
        /** 过策略闸门（必要时弹确认）。 */
        boolean gate(String cap, String target);
        /** 被拒绝时给模型看的那句话。 */
        String denied(String cap);
        /** 往对话里追加一条助手消息（少数工具要报告进度）。 */
        void onMessage(String text);
        /** 当前会话 id（目标、日程这类按会话存的工具要用）。 */
        String sessionId();
        /** 让宿主渲染一张 HTML / 网页卡片。 */
        void onRender(String html, String url);
        /** 给接下来挂上去的图片写一句说明（"这是用户让你看的图片：x.png"）。 */
        void noteImageLabel(String label);
        /** 更新侧栏的待办清单。 */
        void onTodo(String summary);
        /** 弹选项让用户挑，返回所选项（可能为 null）。 */
        String askChoice(String title, String[] options, boolean multi);
        /** 是否 root 身份跑命令。 */
        boolean root();
        /** 让用户确认一件危险操作。 */
        boolean confirm(String title, String text);
        /** 当前主模型名（评审类工具要拿它兜底）。 */
        String modelName();
        /** 宿主信息（版本、日志、会话）——诊断类工具用。 */
        HostService host();
        /** 子代理服务（起一个子代理跑完再回来）。 */
        AgentService agent();
        /** 把渲染出的图片挂到下一轮对话里给模型看。 */
        void attachImage(File file);
    }

    /** 宿主信息：诊断类工具只读不写。 */
    public interface HostService {
        /** 版本、设备、工作区、会话等一眼能看的自检信息。 */
        String info();
        /** 把最近的审计日志导出成可读文本。 */
        String exportLog();
    }

    /** 一个工具：名字、能力档位、说明、参数 schema、实现。 */
    public static abstract class PkgTool {
        public abstract String name();
        /** 过 Policy 闸门用的能力名，例如 "fs.read"。工具清单门禁按它判断。 */
        public abstract String capability();
        /**
         * 按本次参数决定实际要过的能力（默认就是 capability()）。
         * 同一个工具里危险程度不同的 action 可以分开授权，例如 adb 工具：
         * status/connect 是 shell，action=shell 是 adb.shell（恒 CONFIRM）。
         * 旧插件不覆盖它，行为不变。
         */
        public String capability(JSONObject args) { return capability(); }
        public abstract String description();
        /** 参数 schema（ToolCatalog.tool 的第三个参数）。 */
        public abstract JSONObject schema() throws Exception;
        public abstract String call(JSONObject args, Ctx ctx) throws Exception;
    }

    /** 一个服务：名字 + 实现对象。服务包不带工具，只往这里挂东西。 */
    public static final class Service {
        public final String name;
        public final Object impl;
        public Service(String name, Object impl) { this.name = name; this.impl = impl; }
    }

    /**
     * 设置页的一个小节，由包贡献。
     *
     * 这是"界面结构也归包管"的第一块：设置页不再只有宿主写死的那几节，
     * 包可以往列表里加一节——顺序由包的注册顺序决定。
     */
    public interface SettingsSection {
        String id();
        /** 小节标题（中文，短）。 */
        String title();
        /** 渲染顺序：小的在前。默认 100，插件列表占 20。 */
        default int order() { return 100; }
        /** 往卡片里加行；用 rows 的回调保持和宿主同样的样式。 */
        void fill(android.content.Context c, android.widget.LinearLayout card, Rows rows);
    }

    /** 宿主给的行工厂：包只能"要一行"，长什么样由宿主决定。 */
    public interface Rows {
        /** 一行可点的条目。 */
        void row(String label, String sub, android.view.View.OnClickListener click);
        /** 一行开关。返回这一行的 View，包可以自己挂长按。 */
        android.view.View toggle(String label, String sub, boolean on,
                                 android.widget.CompoundButton.OnCheckedChangeListener l);
        /** 分隔线。 */
        void divider();

        /**
         * 一行文本输入（点开弹输入框，保存时回调）。
         * 需要它是因为设置里有"填一个值"这类内容：GitHub token、模型名、路径。
         * 包给标签与当前值，输入框长什么样由宿主决定。
         */
        void input(String label, String sub, String value, OnSave onSave);

        /**
         * 一行"状态"：前面一个圆点表示有没有满足条件（权限、授权这类）。
         * 环境那一节全是这个形状，所以它必须是一个动词而不是拼出来的。
         */
        void status(String label, String sub, boolean ok, android.view.View.OnClickListener click);

        /**
         * 一行"从几个选项里挑一个"（模式选择、镜像源这类）。
         * 包给候选，宿主弹列表；选完回调下标。
         */
        void choose(String label, String sub, String[] options, OnPick onPick);

        /** 一个可展开的多字段表单：包给字段，编辑与保存由宿主负责。 */
        void form(String label, String sub, String title, java.util.List<Field> fields, OnFormSave onSave);
    }

    /** 表单字段（给 form 用）。 */
    public static final class Field {
        public final String key, label, value;
        public final boolean secret;
        public Field(String key, String label, String value, boolean secret) {
            this.key = key; this.label = label; this.value = value; this.secret = secret;
        }
    }

    /** 表单提交回调：拿到 key → 值。 */
    public interface OnFormSave {
        void save(java.util.Map<String, String> values);
    }

    /** 选项回调。 */
    public interface OnPick {
        void pick(int index);
    }

    /** 输入保存回调。 */
    public interface OnSave {
        void save(String value);
    }

    /** 一个配置项（给设置页自动渲染用）。 */
    public static final class Conf {
        public final String key, type, title, def;
        public Conf(String key, String type, String title, String def) {
            this.key = key; this.type = type; this.title = title; this.def = def;
        }
    }

    /** 一个能力包。 */
    public static final class Pkg {
        public final String id;
        public String name;
        /** 设置页里显示的名字；为 null 表示这个包不在"插件"列表里露出。 */
        public String label;
        /** 设置页里的副标题（一句话说清这个能力干什么）。 */
        public String hint;
        public String version = "1.0";
        /** 核心包不可关闭（例如文件系统、基础会话）。 */
        public boolean core;
        /** 依赖的其它包 id。 */
        public final List<String> requires = new ArrayList<>();
        public final List<PkgTool> tools = new ArrayList<>();
        /** 只声明归属、实现仍在旧分发里的工具名。 */
        public final List<String> toolNames = new ArrayList<>();
        public final List<Conf> config = new ArrayList<>();
        public final List<String> skills = new ArrayList<>();
        /** 来自哪里：builtin / anp / market。 */
        public String source = "builtin";
        /** 作用域：user = 正常；lab = ArsNova Mode 的实验室产物（Agens Mode 不加载）。 */
        public String scope = "user";
        /** 包的形态：能力包（工具）或服务包（只有服务）。 */
        public String kind = "tool";
        public static final String KIND_TOOL = "tool";
        public static final String KIND_SERVICE = "service";
        public final List<Service> services = new ArrayList<>();
        /** 这个包往设置页贡献的小节。 */
        public final List<SettingsSection> sections = new ArrayList<>();

        public Pkg(String id, String name) {
            this.id = id;
            this.name = name;
        }

        public JSONObject configSchema() throws Exception {
            JSONObject o = new JSONObject();
            for (Conf c : config) {
                o.put(c.key, new JSONObject().put("type", c.type)
                        .put("title", c.title).put("default", c.def));
            }
            return o;
        }
    }

    private static final Map<String, Pkg> REGISTRY = new LinkedHashMap<>();

    /** 工具名 → 所属包 id。没登记的工具归 core（永远可用），避免漏配导致工具消失。 */
    private static final Map<String, String> OWNER = new LinkedHashMap<>();

    /** 已经搬进内核的工具名；Agent 里对应分支会被跳过。 */
    public static final String[] MIGRATED = {
            "office_preview", "office_pdf",
    };

    // ===================== 注册 =====================

    /** 声明一个包拥有哪些工具（名字即可；实现可以稍后再搬）。 */
    public static void declare(String pkgId, String... toolNames) {
        Pkg p = pkg(pkgId);
        if (p == null) return;
        for (String t : toolNames) {
            OWNER.put(t, pkgId);
            p.toolNames.add(t);
        }
    }

    /** 读一个包的配置项（没设过就用声明里的默认值）。 */
    public static String conf(Context c, String pkgId, String key) {
        Pkg p = pkg(pkgId);
        String def = "";
        if (p != null) {
            for (Conf cf : p.config) if (cf.key.equals(key)) { def = cf.def; break; }
        }
        return Prefs.get(c).getString("pkg_conf_" + pkgId + "_" + key, def);
    }

    /** 写一个包的配置项。 */
    public static void setConf(Context c, String pkgId, String key, String value) {
        Prefs.get(c).edit().putString("pkg_conf_" + pkgId + "_" + key,
                value == null ? "" : value).apply();
    }

    /** 按名字取一个服务；服务包被关掉时返回 null（调用方要显式处理）。 */
    public static Object service(Context c, String name) {
        for (Pkg p : packages()) {
            if (!isOn(c, p)) continue;
            for (Service s : p.services) {
                if (s.name.equals(name)) return s.impl;
            }
        }
        return null;
    }

    /** 这个工具此刻能不能用（所属包关掉就不行）。 */
    public static boolean allowed(Context c, String toolName) {
        String owner = OWNER.get(toolName);
        // 以前这里 return true —— 任何没登记的工具都放行，等于"忘了登记"就是"永久开启"。
        // 现在反过来：没登记就拒绝，只认显式登记过的宿主工具。
        // 没登记 owner 的：只放行宿主自己认识的内置工具名。
        // 兜底集合一开始写成空的，结果 dev_* 这类直接注册在 Agent 里的工具全被饿死
        // （模型那边直接看不到）。用 ToolCatalog 的内置清单当白名单才是对的。
        if (owner == null) return CORE.contains(toolName) || ToolCatalog.knows(toolName);
        // 插件 / MCP 的工具另有自己的开关（启用状态在建立清单时已经过滤过）
        if (owner.startsWith("anp:") || owner.startsWith("mcp:")) return true;
        Pkg p = pkg(owner);
        if (p == null) return false;
        return isOn(c, p);
    }

    /** 宿主自己的工具（不属于任何包），必须在这里登记，否则模型看不到。 */
    public static final java.util.Set<String> CORE = new java.util.HashSet<>();

    public static void core(String... names) {
        for (String n : names) if (n != null) CORE.add(n);
    }

    /** 工具属于哪个包（界面上标"来自 X 包"）。 */
    public static String ownerOf(String toolName) {
        return OWNER.get(toolName);
    }

    public static synchronized void register(Pkg pkg) {
        if (pkg == null || pkg.id == null || pkg.id.isEmpty()) return;
        REGISTRY.put(pkg.id, pkg);
        // 包自带的工具必须自动登记归属。
        // 以前只有 declare() 会写 OWNER；用 p.tools.add(...) 的包全是"未登记"。
        // fail-closed 之后这些工具就被整体拒掉（relay 的 pc_* 就是这么消失的）。
        for (PkgTool t : pkg.tools) {
            try {
                String n = t.name();
                if (n != null && !n.isEmpty()) {
                    OWNER.put(n, pkg.id);
                    pkg.toolNames.add(n);
                }
            } catch (Throwable ignored) {}
        }
    }

    public static synchronized void unregister(String pkgId) {
        REGISTRY.remove(pkgId);
    }

    public static synchronized List<Pkg> packages() {
        return new ArrayList<>(REGISTRY.values());
    }

    /** 全局 Application Context：dex 包拿不到宿主构造时的 Context，只能从这里取。 */
    private static Context APP;

    public static void attach(Context c) {
        if (c != null) APP = c.getApplicationContext();
    }

    public static Context app() { return APP; }

    public static synchronized Pkg pkg(String id) {
        return REGISTRY.get(id);
    }

    public static synchronized List<PkgTool> tools(Context c) {
        List<PkgTool> out = new ArrayList<>();
        for (Pkg p : REGISTRY.values()) {
            if (!isOn(c, p)) continue;
            out.addAll(p.tools);
        }
        return out;
    }

    public static synchronized PkgTool tool(String name) {
        for (Pkg p : REGISTRY.values()) {
            for (PkgTool t : p.tools) {
                if (t.name().equals(name)) return t;
            }
        }
        return null;
    }

    /** 按工具名找它所属的包（插件包的 id 是 anp:<pluginId>）。 */
    public static synchronized Pkg pkgOfTool(String toolName) {
        for (Pkg p : REGISTRY.values()) {
            for (PkgTool t : p.tools) if (t.name().equals(toolName)) return p;
        }
        return null;
    }

    /** 该工具是否已经由内核接管（Agent 的分发据此跳过旧分支）。 */
    public static boolean handles(String name) {
        for (String m : MIGRATED) if (m.equals(name)) return tool(m) != null;
        return tool(name) != null;
    }

    // ===================== 开关 =====================

    public static boolean isOn(Context c, Pkg p) {
        if (p == null) return false;
        if (p.core) return true;
        // 依赖没开，自己也起不来
        for (String dep : p.requires) {
            Pkg d = pkg(dep);
            if (d != null && !isOn(c, d)) return false;
        }
        return Prefs.get(c).getBoolean("pkg_on_" + p.id, true);
    }

    public static void setOn(Context c, String pkgId, boolean on) {
        Pkg p = pkg(pkgId);
        if (p == null || p.core) return;
        Prefs.get(c).edit().putBoolean("pkg_on_" + pkgId, on).apply();
    }

    // ===================== 调用 =====================

    /**
     * 调一个已迁移的工具。
     *
     * @return 工具的返回值；这个工具不归内核管时返回 null（调用方继续走旧分发）。
     *         包被关掉时返回一句人话，不要装作成功。
     */
    public static String call(String name, JSONObject args, Ctx ctx) {
        PkgTool t = tool(name);
        if (t == null) return null;

        Pkg owner = null;
        for (Pkg p : packages()) {
            if (p.tools.contains(t)) { owner = p; break; }
        }
        if (owner != null && !isOn(ctx.app(), owner)) {
            return "错误：" + owner.name + " 这个能力包已被关掉（设置 → 能力包 里可以重新打开）";
        }
        try {
            String cap = t.capability(args);
            if (cap != null && !cap.isEmpty() && Policy.cap(cap) == null) {
                return "错误：当前模式不认识能力 " + cap;
            }
            // 统一闸门：分发口按工具声明的能力先过一遍（档位 DENY / 弹确认 / 审计都在 ctx.gate 里）。
            // 以前闸门完全靠各工具自己在 call() 开头写 ctx.gate —— 漏写的（ui_plugin_install、
            // office_write、plugin_dsh_* 等）等于没有闸门，声明成 CONFIRM 也不会问。
            if (cap != null && !cap.isEmpty()) {
                if (!ctx.gate(cap, gateTarget(name, cap, args))) return ctx.denied(cap);
            }
            ctx.onTool(name, "");
            // 同一调用里工具自己再对同一能力调 ctx.gate() 时不重复弹窗（分发口已经过过闸）。
            Ctx eff = (cap == null || cap.isEmpty()) ? ctx : new GatedCtx(ctx, cap);
            String r = t.call(args, eff);
            return r == null ? "" : r;
        } catch (Throwable e) {
            return "错误：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /**
     * 过闸门时给确认框 / 审计看的"对象"：从工具参数里挑最像目标的那一个。
     * 例如 fs.* 取 path，shell 取 command，net.* 取 url。挑不到就退回工具名。
     */
    private static String gateTarget(String name, String cap, JSONObject args) {
        if (args == null) return name;
        String[] keys;
        if (cap != null && cap.startsWith("fs.")) {
            // fs_restore 没有 path，只有快照 id —— 别让确认框/授权范围显示成工具名（2026-12-27 Low）
            keys = new String[]{"path", "file", "dir", "pattern", "id"};
        } else if ("mcp.call".equals(cap)) {
            // MCP 工具：对象就是工具名本身（以前从参数里挑一个字符串，确认框会显示错东西）
            return name;
        } else if (cap != null && cap.startsWith("net.")) {
            keys = new String[]{"url", "host", "endpoint", "query"};
        } else if ("shell".equals(cap) || "adb.shell".equals(cap)) {
            // adb action=shell 取 command；action=import_key 只有 path，得让确认框看见要导入哪个文件
            keys = new String[]{"command", "cmd", "path", "file"};
        } else if ("pkg.install".equals(cap) || "pkg.uninstall".equals(cap)) {
            // adb install 取 path；adb uninstall 取 package；app_run 取 workspace（没给才退回工程名）
            keys = new String[]{"path", "package", "workspace", "name", "file"};
        } else if ("schedule.add".equals(cap)) {
            // 定时任务确认框必须让人看见「到点要跑的那句话」和频率 —— 只给任务名等于让人盲签（H-2 自审）
            String nm = args.optString("name", "").trim();
            String pr = args.optString("prompt", "").trim();
            String when = args.optString("cron", "").trim();
            if (when.isEmpty()) when = args.optString("daily", "").trim();
            if (when.isEmpty()) when = args.optString("weekly", "").trim();
            if (when.isEmpty()) when = "每 " + Math.max(1, args.optInt("minutes", 60)) + " 分钟";
            String s = nm + "（" + when + "）\n" + pr;
            return s.length() > 600 ? s.substring(0, 600) + "…" : s;
        } else if ("code.exec".equals(cap)) {
            keys = new String[]{"script", "path", "file", "code"};
        } else if ("code.install".equals(cap)) {
            keys = new String[]{"path", "zip", "url", "file", "name", "id"};
        } else if ("app.launch".equals(cap)) {
            keys = new String[]{"package", "app"};
        } else if (cap != null && cap.startsWith("vdisplay.")) {
            // 不取 text：vdisplay_type 输入的可能是密码/验证码，不能进确认框与审计
            keys = new String[]{"session", "package", "app", "component", "target"};
        } else {
            keys = new String[]{"path", "url", "command", "cmd", "file", "package", "query", "name", "text"};
        }
        for (String k : keys) {
            Object v = args.opt(k);
            if (!(v instanceof String)) continue;
            String s = ((String) v).trim();
            if (s.isEmpty()) continue;
            return s.length() > 160 ? s.substring(0, 160) + "…" : s;
        }
        // vdisplay_close(all=true) 没有槽名：给个固定范围 "all"，让「本任务内都允许」能记住它
        if (cap != null && cap.startsWith("vdisplay.") && args.optBoolean("all", false)) return "all";
        return name;
    }

    /**
     * 已在内核分发口过过闸的上下文：工具内部再对自己的能力调 gate() 直接放行，
     * 其余能力（例如 net_fetch 另外要过的 net.egress）仍走原来的闸门。
     */
    private static final class GatedCtx implements Ctx {
        private final Ctx base;
        private final String cleared;
        public GatedCtx(Ctx base, String cleared) { this.base = base; this.cleared = cleared; }
        public Context app() { return base.app(); }
        public File workspace() { return base.workspace(); }
        public void onTool(String n, String d) { base.onTool(n, d); }
        public boolean gate(String cap, String target) {
            return (cleared != null && cleared.equals(cap)) || base.gate(cap, target);
        }
        public String denied(String cap) { return base.denied(cap); }
        public void onMessage(String text) { base.onMessage(text); }
        public String sessionId() { return base.sessionId(); }
        public void onRender(String html, String url) { base.onRender(html, url); }
        public void noteImageLabel(String label) { base.noteImageLabel(label); }
        public void onTodo(String summary) { base.onTodo(summary); }
        public String askChoice(String title, String[] options, boolean multi) { return base.askChoice(title, options, multi); }
        public boolean root() { return base.root(); }
        public boolean confirm(String title, String text) { return base.confirm(title, text); }
        public String modelName() { return base.modelName(); }
        public HostService host() { return base.host(); }
        public AgentService agent() { return base.agent(); }
        public void attachImage(File file) { base.attachImage(file); }
    }

    // ===================== 说明 =====================

    /** 给界面用：列出所有包和它们的开关状态。 */
    public static JSONArray describe(Context c) throws Exception {
        JSONArray arr = new JSONArray();
        for (Pkg p : packages()) {
            JSONObject o = new JSONObject();
            o.put("id", p.id);
            o.put("name", p.name);
            o.put("version", p.version);
            o.put("core", p.core);
            o.put("source", p.source);
            o.put("on", isOn(c, p));
            JSONArray tn = new JSONArray();
            for (String n : p.toolNames) tn.put(n);
            for (PkgTool t : p.tools) if (!p.toolNames.contains(t.name())) tn.put(t.name());
            o.put("tools", tn);
            o.put("requires", new JSONArray(p.requires));
            o.put("config", p.configSchema());
            arr.put(o);
        }
        return arr;
    }
}
