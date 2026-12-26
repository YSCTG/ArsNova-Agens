import com.arsnova.agens.MigratePolicy;
import com.arsnova.agens.Policy;
import com.arsnova.agens.ProcRegistry;
import com.arsnova.agens.Run;
import com.arsnova.agens.ToolPolicy;

public class PolicyVsTest {
    static int fail = 0, pass = 0;
    static void eq(String name, Object got, Object want) {
        if (String.valueOf(got).equals(String.valueOf(want))) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + " got=" + got + " want=" + want); }
    }

    static String srcDir() {
        return System.getProperty("arsnova.src", "android/src/com/arsnova/agens");
    }

    static String fileText(String name) {
        try { return new String(java.nio.file.Files.readAllBytes(
                new java.io.File(srcDir(), name).toPath()), "UTF-8"); }
        catch (Throwable ignored) { return ""; }
    }

    /** 拼起宿主源码（除 Policy 自己）用于「每个 CONFIRM 能力都有人用」的源码级断言。 */
    static String hostSources() {
        java.io.File dir = new java.io.File(srcDir());
        StringBuilder sb = new StringBuilder();
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return "";
        for (java.io.File f : fs) {
            String n = f.getName();
            if (!n.endsWith(".java") || n.equals("Policy.java")) continue;
            try { sb.append(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8")).append('\n'); }
            catch (Throwable ignored) {}
        }
        return sb.toString();
    }

    /**
     * 源码级「能力真的被声明」：只认两类写法 ——
     *   capability(...) { return "xxx"; } 的字面量，或显式 .gate("xxx", …) / .allow("xxx", …) 调用。
     * 不再用整段源码 substring 搜索：那样 Kernel/Plugin 里提到 "code.exec" 就能让
     * DshProbeTool 悄悄改回 shell 还通过测试（2026-12-26 自审）。
     */
    static java.util.Set<String> declaredCaps(String src) {
        java.util.Set<String> out = new java.util.HashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("String\\s+capability\\([^)]*\\)\\s*\\{\\s*return\\s+\"([a-z][a-z0-9.]*)\"\\s*;")
                .matcher(src);
        while (m.find()) out.add(m.group(1));
        java.util.regex.Matcher g = java.util.regex.Pattern
                .compile("\\.(?:gate|allow)\\(\\s*\"([a-z][a-z0-9.]*)\"")
                .matcher(src);
        while (g.find()) out.add(g.group(1));
        return out;
    }

    /** 假进程：只为了验证 ProcRegistry 的取消语义（不真的起子进程）。 */
    static final class FakeProc extends Process {
        volatile boolean killed = false;
        public java.io.OutputStream getOutputStream() { return null; }
        public java.io.InputStream getInputStream() { return null; }
        public java.io.InputStream getErrorStream() { return null; }
        public int waitFor() { return 0; }
        public int exitValue() { return 0; }
        public void destroy() { killed = true; }
        public Process destroyForcibly() { killed = true; return this; }
    }

    static String sha256File(String path) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(java.nio.file.Files.readAllBytes(new java.io.File(path).toPath()));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable ignored) { return null; }
    }

    /** 某个 PkgTool 子类 capability() 的字面量（按 "class X extends Kernel.PkgTool" 定位）。 */
    static String capOfClass(String src, String cls) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("class\\s+" + cls + "\\s+extends\\s+Kernel\\.PkgTool[\\s\\S]*?"
                        + "String\\s+capability\\(\\)\\s*\\{\\s*return\\s+\"([a-z][a-z0-9.]*)\"")
                .matcher(src);
        return m.find() ? m.group(1) : null;
    }
    public static void main(String[] a) {
        eq("vdisplay.session registered", Policy.cap("vdisplay.session") != null, true);
        eq("vdisplay.read registered", Policy.cap("vdisplay.read") != null, true);
        eq("vdisplay.capture registered", Policy.cap("vdisplay.capture") != null, true);
        eq("vdisplay.act registered", Policy.cap("vdisplay.act") != null, true);
        // session: 主档 VD → 没有 vdOk 就 DENY；有 vdOk 变 CONFIRM
        eq("session no backend → DENY", Policy.decide("vdisplay.session", false, true, false, false), Policy.Decision.DENY);
        eq("session w/ a11y only → DENY", Policy.decide("vdisplay.session", false, true, false, false), Policy.Decision.DENY);
        eq("session w/ vd → CONFIRM", Policy.decide("vdisplay.session", false, false, false, true), Policy.Decision.CONFIRM);
        // read/capture/act: 主档 A11Y，备选 VD
        // 2026-12-20：vdisplay.* 全部挂 VD 档 —— 只有无障碍没有虚拟屏后端时不该出现必败工具
        eq("read a11y only → DENY", Policy.decide("vdisplay.read", false, true, false, false), Policy.Decision.DENY);
        eq("read vd → AUTO", Policy.decide("vdisplay.read", false, false, false, true), Policy.Decision.AUTO);
        eq("read nothing → DENY", Policy.decide("vdisplay.read", false, false, false, false), Policy.Decision.DENY);
        eq("act a11y only → DENY", Policy.decide("vdisplay.act", false, true, false, false), Policy.Decision.DENY);
        eq("act vd → AUTO", Policy.decide("vdisplay.act", false, false, false, true), Policy.Decision.AUTO);
        eq("capture vd → AUTO", Policy.decide("vdisplay.capture", false, false, false, true), Policy.Decision.AUTO);
        eq("capture a11y only → DENY", Policy.decide("vdisplay.capture", false, true, false, false), Policy.Decision.DENY);
        // 旧行为不变
        eq("fs.read always AUTO", Policy.decide("fs.read", false, false, false, false), Policy.Decision.AUTO);
        eq("code.install CONFIRM", Policy.decide("code.install", false, false, false, false), Policy.Decision.CONFIRM);
        eq("unknown cap DENY", Policy.decide("nope", true, true, true, true), Policy.Decision.DENY);
        eq("4-arg decide(vdisplay.session) DENY", Policy.decide("vdisplay.session", true, true, true), Policy.Decision.DENY);
        // ---- 2026-12-20 安全收口：adb.shell / neverAuto / 授权边界 ----
        eq("adb.shell registered", Policy.cap("adb.shell") != null, true);
        eq("adb.shell CONFIRM", Policy.decide("adb.shell", false, false, false, false), Policy.Decision.CONFIRM);
        eq("shell still AUTO", Policy.decide("shell", false, false, false, false), Policy.Decision.AUTO);
        eq("neverAuto adb.shell", Policy.neverAuto("adb.shell"), true);
        eq("neverAuto vdisplay.session", Policy.neverAuto("vdisplay.session"), true);
        eq("neverAuto vdisplay.act", Policy.neverAuto("vdisplay.act"), true);
        eq("neverAuto code.exec", Policy.neverAuto("code.exec"), true);
        eq("neverAuto vdisplay.read=false", Policy.neverAuto("vdisplay.read"), false);
        eq("neverAuto shell=false", Policy.neverAuto("shell"), false);
        eq("neverAuto fs.write=false", Policy.neverAuto("fs.write"), false);
        eq("neverAuto null=false", Policy.neverAuto(null), false);
        // scopeOf
        eq("scopeOf vdisplay slot", Policy.scopeOf("vdisplay.session", "work1"), "work1");
        eq("scopeOf vdisplay toolname", Policy.scopeOf("vdisplay.session", "vdisplay_open"), "");
        eq("scopeOf vdisplay weird", Policy.scopeOf("vdisplay.act", "a b"), "");
        eq("scopeOf fs dir", Policy.scopeOf("fs.write", "/sdcard/Download/a.txt"), "/sdcard/Download");
        eq("scopeOf net host", Policy.scopeOf("net.fetch", "GET https://example.com/x?q=1"), "example.com");
        // 授权边界（以前裸 startsWith 可绕过）
        eq("fs same dir", Policy.scopeCovers("fs.write", "/a/b", "/a/b"), true);
        eq("fs subdir", Policy.scopeCovers("fs.write", "/a/b/c", "/a/b"), true);
        eq("fs prefix trap blocked", Policy.scopeCovers("fs.write", "/a/bc", "/a/b"), false);
        eq("net same host", Policy.scopeCovers("net.fetch", "example.com", "example.com"), true);
        eq("net subdomain", Policy.scopeCovers("net.fetch", "api.example.com", "example.com"), true);
        eq("net suffix trap blocked", Policy.scopeCovers("net.fetch", "example.com.evil.tld", "example.com"), false);
        eq("net case-insensitive", Policy.scopeCovers("net.fetch", "Example.COM", "example.com"), true);
        eq("vd exact slot", Policy.scopeCovers("vdisplay.session", "work1", "work1"), true);
        eq("vd other slot", Policy.scopeCovers("vdisplay.session", "work2", "work1"), false);
        eq("vd empty grant rejected", Policy.scopeCovers("vdisplay.session", "work1", ""), false);
        eq("vd toolname scope rejected", Policy.scopeCovers("vdisplay.session", "", "work1"), false);
        eq("cap-level empty grant ok", Policy.scopeCovers("shell", "", ""), true);
        eq("scoped grant no longer wildcards", Policy.scopeCovers("shell", "", "/some/dir"), false);
        eq("summary has adb.shell", Policy.summary(false, false, false, false).contains("adb.shell"), true);
        eq("summary has adb.shell w/o vd", Policy.summary(false, true, false, false).contains("adb.shell"), true);
        eq("summary no vdisplay w/o backend", Policy.summary(false, true, false, false).contains("vdisplay.session"), false);
        // ---- 2026-12-26 安全 High 修复：H-1（adb 注入 + 能力接线）/ H-2（定时任务确认）/ H-3（probe→code.exec） ----
        eq("adb shell → adb.shell", ToolPolicy.adbCapability("shell"), "adb.shell");
        eq("adb import_key → adb.shell", ToolPolicy.adbCapability("import_key"), "adb.shell");
        eq("adb install → pkg.install", ToolPolicy.adbCapability("install"), "pkg.install");
        eq("adb uninstall → pkg.uninstall", ToolPolicy.adbCapability("uninstall"), "pkg.uninstall");
        eq("adb status → shell", ToolPolicy.adbCapability("status"), "shell");
        eq("adb connect → shell", ToolPolicy.adbCapability("connect"), "shell");
        eq("adb pair → shell", ToolPolicy.adbCapability("pair"), "shell");
        eq("adb null → shell", ToolPolicy.adbCapability(null), "shell");
        eq("pkg.install CONFIRM", Policy.decide("pkg.install", false, false, false, false), Policy.Decision.CONFIRM);
        eq("pkg.uninstall CONFIRM", Policy.decide("pkg.uninstall", false, false, false, false), Policy.Decision.CONFIRM);
        eq("neverAuto pkg.install", Policy.neverAuto("pkg.install"), true);
        eq("neverAuto pkg.uninstall", Policy.neverAuto("pkg.uninstall"), true);
        eq("extreme pkg.install", Policy.extreme("pkg.install"), true);
        eq("safeAdbPath ok", ToolPolicy.safeAdbPath("/sdcard/ArsNovaAgens/a.apk"), true);
        eq("safeAdbPath unicode+space ok", ToolPolicy.safeAdbPath("/sdcard/我的 应用/a.apk"), true);
        eq("safeAdbPath quote rejected", ToolPolicy.safeAdbPath("/sdcard/x\"; id; echo \""), false);
        eq("safeAdbPath dollar rejected", ToolPolicy.safeAdbPath("/sdcard/$(id).apk"), false);
        eq("safeAdbPath backtick rejected", ToolPolicy.safeAdbPath("/sdcard/`id`.apk"), false);
        eq("safeAdbPath semicolon rejected", ToolPolicy.safeAdbPath("/sdcard/a;id.apk"), false);
        eq("safeAdbPath relative rejected", ToolPolicy.safeAdbPath("sdcard/a.apk"), false);
        eq("safeAdbPath newline rejected", ToolPolicy.safeAdbPath("/sdcard/a\nrm -rf /"), false);
        eq("safeAdbPath empty rejected", ToolPolicy.safeAdbPath(""), false);
        eq("safePackage ok", ToolPolicy.safePackage("com.example.app"), true);
        eq("safePackage semicolon rejected", ToolPolicy.safePackage("com.x; id"), false);
        eq("safePackage flag rejected", ToolPolicy.safePackage("-r"), false);
        eq("safePackage single segment rejected", ToolPolicy.safePackage("com"), false);
        eq("safeComponent ok", ToolPolicy.safeComponent("com.example.app.MainActivity$Inner"), true);
        eq("safeComponent injection rejected", ToolPolicy.safeComponent("com.x.Main; id"), false);
        // H-2：schedule.add = CONFIRM + 后台硬拒；agent.spawn 仍是 AUTO
        eq("schedule.add registered", Policy.cap("schedule.add") != null, true);
        eq("schedule.add CONFIRM", Policy.decide("schedule.add", false, false, false, false), Policy.Decision.CONFIRM);
        eq("neverAuto schedule.add", Policy.neverAuto("schedule.add"), true);
        eq("neverAuto agent.spawn=false", Policy.neverAuto("agent.spawn"), false);
        // H-1：零引用的死能力已删（ADB 档在 Agent 里恒 false，永远 DENY）
        eq("sys.settings removed", Policy.cap("sys.settings") == null, true);
        eq("sys.input removed", Policy.cap("sys.input") == null, true);
        // 源码级：每个 CONFIRM 能力都必须在 Policy 之外被某个工具声明/显式过闸（防止再出现 pkg.install 这种空转能力）
        String src = hostSources();
        eq("host sources loaded", src.length() > 10000, true);
        // 具体工具的能力声明（源码级；H-3/H-2/H-1 的回归哨兵 —— 改回 AUTO 能力就红）
        String appSrc = fileText("PkgApp.java");
        String schedSrc = fileText("PkgSchedule.java");
        String importSrc = fileText("PkgImport.java");
        eq("plugin_dsh_probe → code.exec", capOfClass(importSrc, "DshProbeTool"), "code.exec");
        eq("schedule_add → schedule.add", capOfClass(schedSrc, "Add"), "schedule.add");
        eq("app_run → pkg.install", capOfClass(appSrc, "Run"), "pkg.install");
        eq("apk_install → pkg.install", capOfClass(appSrc, "Install"), "pkg.install");
        eq("adb capability via ToolPolicy", java.util.regex.Pattern
                .compile("capability\\(JSONObject\\s+a\\)\\s*\\{\\s*return\\s+ToolPolicy\\.adbCapability\\(")
                .matcher(appSrc).find(), true);
        java.util.Set<String> decls = declaredCaps(src);
        // adb 工具的能力由 ToolPolicy.adbCapability 按 action 分派：它的全部返回值都算已接线
        for (String act : new String[]{"shell", "import_key", "install", "uninstall"}) {
            decls.add(ToolPolicy.adbCapability(act));
        }
        int confirmCaps = 0;
        for (String n : Policy.names()) {
            Policy.Cap c = Policy.cap(n);
            if (c != null && c.decision == Policy.Decision.CONFIRM) {
                confirmCaps++;
                eq("CONFIRM cap declared by a tool: " + n, decls.contains(n), true);
            }
        }
        eq("has CONFIRM caps", confirmCaps >= 8, true);
        // Run.dangerousCommand：H-2 依赖它把无人值守的不可回滚命令变成一次「无人可确认 → 拒绝」
        eq("danger rm -rf /sdcard", Run.dangerousCommand("rm -rf /sdcard/Download"), true);
        eq("danger rm quoted", Run.dangerousCommand("rm -rf \"/sdcard/Download\""), true);
        eq("danger rm single-quoted", Run.dangerousCommand("rm -rf '/sdcard/Download'"), true);
        eq("danger rm --", Run.dangerousCommand("rm -rf -- /sdcard/Download"), true);
        eq("danger rm --no-preserve-root", Run.dangerousCommand("rm -rf --no-preserve-root /sdcard/Download"), true);
        eq("danger rm root", Run.dangerousCommand("rm -rf --no-preserve-root /"), true);
        eq("danger rm -r -f", Run.dangerousCommand("rm -r -f /storage/emulated/0"), true);
        eq("danger find -delete", Run.dangerousCommand("find /sdcard/Download -delete"), true);
        eq("danger pm uninstall", Run.dangerousCommand("pm uninstall com.example.app"), true);
        eq("safe rm build", Run.dangerousCommand("rm -rf build/"), false);
        eq("safe ls", Run.dangerousCommand("ls -la /sdcard"), false);
        eq("safe echo rm", Run.dangerousCommand("echo rm"), false);
        eq("safe find name", Run.dangerousCommand("find /sdcard -name '*.tmp'"), false);
        // H-5：AbTools.EXPECT_SHA256 必须等于 android/assets/abt.zip 的 SHA-256（换包必须同步常量）；
        // 并且不能再有第三方代理回退。
        String abSrc = fileText("AbTools.java");
        java.util.regex.Matcher am = java.util.regex.Pattern
                .compile("EXPECT_SHA256\\s*=\\s*\"([0-9a-fA-F]{64})\"")
                .matcher(abSrc);
        String abWant = am.find() ? am.group(1).toLowerCase() : null;
        eq("AbTools.EXPECT_SHA256 present", abWant != null && abWant.length() == 64, true);
        eq("AbTools has no third-party proxy URL", abSrc.contains("https://gh-proxy"), false);
        java.io.File abRoot = new java.io.File(srcDir()).getParentFile().getParentFile()
                .getParentFile().getParentFile();
        java.io.File abZip = new java.io.File(new java.io.File(abRoot, "assets"), "abt.zip");
        eq("abt.zip present", abZip.isFile(), true);
        if (abZip.isFile()) {
            eq("abt.zip matches EXPECT_SHA256", sha256File(abZip.getAbsolutePath()), abWant);
        }
        // H-4：ProcRegistry 按「发起线程」精确取消（并发会话互不误杀）
        FakeProc p1 = new FakeProc();
        ProcRegistry.track(p1);
        eq("registry tracks current thread", ProcRegistry.size(), 1);
        eq("killFor(other thread) does nothing", ProcRegistry.killFor(new Thread()), false);
        eq("other-thread kill leaves process alive", p1.killed, false);
        eq("killFor(owner) kills", ProcRegistry.killFor(Thread.currentThread()), true);
        eq("killed flag set", p1.killed, true);
        eq("registry empty after kill", ProcRegistry.size(), 0);
        final FakeProc pA = new FakeProc();
        final Thread worker = new Thread(new Runnable() {
            @Override public void run() { ProcRegistry.track(pA); }
        });
        worker.start();
        try { worker.join(2000); } catch (InterruptedException ignored) {}
        ProcRegistry.killCurrent();   // 主线程取消：不能误杀 worker 线程名下的进程
        eq("killCurrent does not kill other thread's proc", pA.killed, false);
        // 注意：worker 线程已退出，但 map 的 key 仍是那个 Thread 对象
        eq("killFor(worker) kills its own proc", ProcRegistry.killFor(worker), true);
        eq("worker proc killed", pA.killed, true);
        FakeProc p2 = new FakeProc();
        ProcRegistry.track(p2);
        ProcRegistry.untrack(p2);
        eq("untrack removes", ProcRegistry.size(), 0);
        // 安全 Medium（2026-12-26）：危险代码判定 / npm / 迁移偏好白名单
        eq("danger code python rmtree", Run.dangerousCode("import shutil; shutil.rmtree('/sdcard')"), true);
        eq("danger code python os.system", Run.dangerousCode("import os; os.system('pm uninstall com.x')"), true);
        eq("danger code python subprocess", Run.dangerousCode("import subprocess; subprocess.run(['id'])"), true);
        eq("danger code python from-import rmtree", Run.dangerousCode("from shutil import rmtree\nrmtree('/sdcard/Download')"), true);
        eq("danger code python import as", Run.dangerousCode("import os as o; o.system('id')"), true);
        eq("danger code python from os import", Run.dangerousCode("from os import system; system('id')"), true);
        eq("danger code python __import__", Run.dangerousCode("__import__('os').system('id')"), true);
        eq("danger code node child_process", Run.dangerousCode("const cp = require('child_process'); cp.execSync('rm -rf /sdcard')"), true);
        eq("danger code node rmSync", Run.dangerousCode("require('fs').rmSync('/sdcard/Download', {recursive:true})"), true);
        eq("danger code node rimraf", Run.dangerousCode("rimraf('/sdcard/Download')"), true);
        eq("danger code node require fs rm", Run.dangerousCode("require('fs').rm('/sdcard/Download', {recursive:true}, ()=>{})"), true);
        eq("danger code node destructured rm", Run.dangerousCode("const {rm}=require('node:fs/promises'); rm('/sdcard/x',{recursive:true})"), true);
        eq("danger code node fsp rm", Run.dangerousCode("const fsp=require('node:fs/promises'); fsp.rm('/sdcard/x',{recursive:true})"), true);
        eq("safe code python print", Run.dangerousCode("print(sum(range(10)))"), false);
        eq("safe code node math", Run.dangerousCode("console.log(1 + 1)"), false);
        eq("safe code relative rmtree", Run.dangerousCode("shutil.rmtree('build')"), false);
        eq("safe code relative rmSync", Run.dangerousCode("require('fs').rmSync('dist', {recursive:true})"), false);
        eq("safe code comment line", Run.dangerousCode("# 不用 subprocess\nprint(1)"), false);
        eq("danger inline node via sh", Run.dangerousCommand("node -e \"require('fs').rmSync('/sdcard/Download',{recursive:true})\""), true);
        eq("safe inline node via sh", Run.dangerousCommand("node -e \"console.log(1)\""), false);
        eq("npm install dangerous", Run.dangerousNpm("install"), true);
        eq("npm exec dangerous", Run.dangerousNpm("exec"), true);
        eq("npm init dangerous", Run.dangerousNpm("init"), true);
        eq("npm abbrev inst dangerous", Run.dangerousNpm("inst"), true);
        eq("npm abbrev t dangerous", Run.dangerousNpm("t"), true);
        eq("npm empty dangerous", Run.dangerousNpm(""), true);
        eq("npm ls safe", Run.dangerousNpm("ls"), false);
        eq("migrate sanitize effort int rejected", MigratePolicy.sanitizeValue("reasoning_effort", 1), null);
        eq("migrate sanitize effort ok", MigratePolicy.sanitizeValue("reasoning_effort", "HIGH"), "high");
        eq("migrate sanitize max_turns string rejected", MigratePolicy.sanitizeValue("max_turns", "0.5"), null);
        eq("migrate sanitize max_turns clamp hi", MigratePolicy.sanitizeValue("max_turns", 99999), 400);
        eq("migrate sanitize max_turns clamp lo", MigratePolicy.sanitizeValue("max_turns", 5), 20);
        eq("migrate sanitize jury long rejected", MigratePolicy.sanitizeValue("jury_models", new String(new char[600]).replace('\0', 'a')), null);
        eq("migrate whitelist harmless", MigratePolicy.importableKey("reasoning_effort"), true);
        eq("migrate whitelist reject exec_ok_", MigratePolicy.importableKey("exec_ok_demo"), false);
        eq("migrate whitelist reject mode", MigratePolicy.importableKey("mode"), false);
        eq("migrate whitelist reject plug_on_", MigratePolicy.importableKey("plug_on_x"), false);
        eq("migrate whitelist reject base_url", MigratePolicy.importableKey("base_url"), false);
        eq("migrate whitelist reject ext_token", MigratePolicy.importableKey("ext_token"), false);
        eq("migrate consent prefix exec_ok_", MigratePolicy.consentKey("exec_ok_x"), true);
        eq("migrate consent prefix market_ok_", MigratePolicy.consentKey("market_ok_x"), true);
        eq("migrate consent prefix uiplug_key_", MigratePolicy.consentKey("uiplug_key_pkg"), true);
        eq("migrate state key plug_on_", MigratePolicy.pluginStateKey("plug_on_x"), true);
        eq("migrate state key pkg_on_anp:", MigratePolicy.pluginStateKey("pkg_on_anp:x"), true);
        System.out.println(pass + " pass, " + fail + " fail");
        System.exit(fail == 0 ? 0 : 1);
    }
}
