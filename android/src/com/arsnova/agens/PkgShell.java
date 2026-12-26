package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;

/**
 * 能力包：命令行与运行时。
 *
 * 这一族分两批搬：
 *   ✅ job_*（4 个）——只依赖 `Jobs` 这个公共类，干净利落；
 *   ⏳ sh / python / node / npm / py_install / py_packages——它们要 `Tools.ensure`、
 *      `Shell.runApp`、`runProcess`、`downloadBytes`、`dangerousCommand` 这些
 *      Agent 私有辅助，得先抽成公共工具类（`Run.java`）才搬得动。
 *      硬搬过一次，32 个编译错误，回退了——不留跑不通的代码。
 */
public final class PkgShell {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("shell", "命令行与运行时");
        p.version = "1.1";
        p.requires.add("fs");
        p.tools.add(new JobStart());
        p.tools.add(new JobList());
        p.tools.add(new JobOutput());
        p.tools.add(new JobKill());
        Kernel.register(p);
        p.tools.add(new ShTool());
        p.tools.add(new PythonTool());
        p.tools.add(new PyInstall());
        p.tools.add(new PyPackages());
        p.tools.add(new NodeTool());
        p.tools.add(new NpmTool());

        // 登记归属：没有这一步，OWNER 表里查不到这些名字，
        // allowed() 会把它当成"没有归属的 core 工具"，关包也不生效。
        Kernel.declare("shell", "sh", "python", "py_install", "py_packages", "node", "npm",
                "job_start", "job_list", "job_output", "job_kill");
    }

    static final class JobStart extends Kernel.PkgTool {
        public String name() { return "job_start"; }
        public String capability() { return "shell"; }
        public String description() { return "起一个后台命令，立刻返回任务 id；用 job_output 看输出。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"command", "label"}, new String[]{"string", "string"},
                    new String[]{"要执行的命令", "显示名"}),
                    new String[]{"command"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String cmd = a.optString("command", "").trim();
            if (cmd.isEmpty()) return "错误：command 不能为空";
            // 和前台 sh 用同一套闸门。以前这里直接 Job.start，
            // 把命令丢进后台就绕过了危险命令确认 —— 同一个动作不该有两条授权路径。
            if (!ctx.gate("shell", "$ " + cmd)) return ctx.denied("shell");
            if (Run.dangerousCommand(cmd)) {
                if (!ctx.confirm("危险命令（不可回滚）", cmd)) {
                    return "用户拒绝了这条命令。不要换个写法重试。";
                }
            }
            Jobs.Job j = Jobs.start(ctx.app(), cmd, a.optString("label", ""));
            ctx.onTool("job_start", j.label);
            return "已启动后台任务 " + j.id + "（" + j.label + "）。用 job_output 看输出，job_list 看全部。";
        }
    }

    static final class JobList extends Kernel.PkgTool {
        public String name() { return "job_list"; }
        public String capability() { return "fs.read"; }
        public String description() { return "列后台任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            java.util.List<Jobs.Job> all = Jobs.all();
            if (all.isEmpty()) return "没有后台任务。";
            StringBuilder sb = new StringBuilder();
            for (Jobs.Job j : all) {
                sb.append(j.id).append("  ").append(j.label).append("  ").append(j.status()).append('\n');
            }
            return sb.toString();
        }
    }

    static final class JobOutput extends Kernel.PkgTool {
        public String name() { return "job_output"; }
        public String capability() { return "fs.read"; }
        public String description() { return "读后台任务的输出（wait 秒内等它出结果）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id", "wait"}, new String[]{"string", "integer"},
                    new String[]{"任务 id", "等待秒数"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            Jobs.Job j = Jobs.get(id);
            if (j == null) return "错误：没有这个任务 " + id;
            String out = Jobs.output(j, Math.max(0, a.optInt("wait", 0)) * 1000L);
            if (out.length() > 8000) out = "…（只显示尾部）\n" + out.substring(out.length() - 8000);
            return "[" + j.id + " " + j.status() + "]\n" + out;
        }
    }

    static final class JobKill extends Kernel.PkgTool {
        public String name() { return "job_kill"; }
        public String capability() { return "shell"; }
        public String description() { return "结束后台任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"任务 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Jobs.Job j = Jobs.get(a.optString("id", "").trim());
            if (j == null) return "错误：没有这个任务";
            Jobs.kill(j);
            return "已请求结束 " + j.id;
        }
    }

    static final class ShTool extends Kernel.PkgTool {
        public String name() { return "sh"; }
        public String capability() { return "shell"; }
        public String description() { return "在手机本地跑一条 shell 命令（app 身份，不是 root）。长任务用 job_start。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"command", "description", "timeout"}, new String[]{"string", "string", "integer"}, new String[]{"命令", "显示名", "超时秒"}), new String[]{"command"}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
            String command = a.optString("command", "");
            String description = a.optString("description", "");
            int timeoutSec = a.optInt("timeout", 120);
            if (timeoutSec <= 0) timeoutSec = 120;
            if (timeoutSec > 600) timeoutSec = 600;
            if (command == null || command.trim().isEmpty()) return "错误：空命令";
            String toolErr = Tools.ensure(c);
            if (toolErr != null) return "错误：" + toolErr;
            if (!ctx.gate("shell", "$ " + command)) return ctx.denied("shell");
            if (Run.dangerousCommand(command)) {
                if (!ctx.confirm("危险命令（不可回滚）", command)) {
                    return "用户拒绝了这条命令。不要换个写法重试。";
                }
            }
            String shDesc = description == null ? "" : description.trim();
            ctx.onTool("sh", shDesc.isEmpty() ? command : shDesc);
            Shell.Res rr = ctx.root() ? Shell.runRoot(command, timeoutSec * 1000L)
                    : Shell.runApp(command, timeoutSec * 1000L);
            String body0 = rr.out == null ? "" : rr.out;
            if (body0.length() > 24000) body0 = body0.substring(0, 24000) + "\n…已截断";
            return "exit=" + rr.code + "  (" + rr.ms + "ms)\n" + body0;
        }
    }

    static final class PythonTool extends Kernel.PkgTool {
        public String name() { return "python"; }
        public String capability() { return "shell"; }
        public String description() { return "跑一段 Python 代码（内嵌 CPython）。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"code", "description", "timeout"}, new String[]{"string", "string", "integer"}, new String[]{"代码", "显示名", "超时秒"}), new String[]{"code"}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
                        String code = a.optString("code", "");
            if (code == null || code.trim().isEmpty()) return "错误：空代码";
            if (!ctx.gate("shell", "python")) return ctx.denied("shell");
            // 2026-12-26（安全 Medium）：python 以前不查危险操作 —— shutil.rmtree / os.system
            // 能绕过 sh 的不可回滚确认，Headless 定时任务里也能删。命中就照 sh 的规矩来。
            if (Run.dangerousCode(code)) {
                if (!ctx.confirm("危险代码（不可回滚）", Run.capForConfirm(code))) {
                    return "用户拒绝了这段代码（命中不可回滚：执行外部命令 / 递归删除）。不要换个写法重试。";
                }
            }
            int secs = a.optInt("timeout", 30);
            if (secs <= 0) secs = 30;
            if (secs > 600) secs = 600;
            String pyDesc = a.optString("description", "").trim();
            ctx.onTool("python", pyDesc.isEmpty() ? code.split("\n")[0] : pyDesc);
            Python.Result r = Python.run(c, code, secs * 1000);
            String out = r.out == null ? "" : r.out;
            if (out.length() > 20000) out = out.substring(0, 20000) + "\n…已截断";
            return "exit=" + r.code + "  (" + r.ms + "ms)\n" + out;
        }
    }

    static final class PyInstall extends Kernel.PkgTool {
        public String name() { return "py_install"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "装一个 wheel 或从 URL 下载后装。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"package", "url"}, new String[]{"string", "string"}, new String[]{"包名", "wheel 地址"}), new String[]{}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
                        String url = a.optString("url", "").trim();
            File w;
            if (!url.isEmpty()) {
                // 从 URL 下载到缓存再装（轮子通常比手抄方便）
                if (!ctx.gate("net.fetch", url)) return ctx.denied("net.fetch");
                File dir = new File(c.getCacheDir(), "wheels");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                String fname = url.substring(url.lastIndexOf('/') + 1);
                if (fname.isEmpty()) fname = "download.whl";
                w = new File(dir, fname);
                try {
                    byte[] bytes = Run.downloadBytes(url);
                    if (bytes == null || bytes.length == 0) return "错误：下载失败（空内容）";
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(w);
                    fo.write(bytes);
                    fo.close();
                } catch (Exception e) {
                    return "错误：下载失败 " + e.getMessage();
                }
            } else {
                String rel = a.optString("path", "");
                w = new File(ctx.workspace(), rel);
                if (!w.isFile()) return "错误：工作区里没有 " + rel;
            }
            PyLib.Result r = PyLib.install(c, w);
            StringBuilder msg = new StringBuilder(r.message);

            // 依赖自动安装（默认开；给 deps:false 可关）
            if (a.optBoolean("deps", true)) {
                String index = a.optString("index", "").trim();
                if (index.isEmpty()) {
                    index = Prefs.get(c).getString("py_index", PyDeps.DEFAULT_INDEX);
                }
                if (!ctx.gate("net.fetch", index)) return msg.append("\n（用户拒绝了联网装依赖）").toString();
                PyDeps.Outcome deps = PyDeps.installDeps(c, w, index, 6);
                String desc = deps.describe();
                if (!desc.isEmpty()) msg.append("\n").append(desc);
                if (!deps.failed.isEmpty()) {
                    msg.append("\n提示：装不上的依赖仍会在 import 时报错；").append(
                            "国内访问不了 PyPI 的话，可以在设置里把索引换成镜像。");
                }
            }
            return msg.toString();
        }
    }

    static final class PyPackages extends Kernel.PkgTool {
        public String name() { return "py_packages"; }
        public String capability() { return "fs.read"; }
        public String description() { return "列出已装的第三方 Python 包。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
                        List<String> ps = PyLib.list(c);
            if (ps.isEmpty()) return "（还没有装第三方包）";
            StringBuilder sb = new StringBuilder();
            for (String p : ps) sb.append("- ").append(p).append('\n');
            return sb.toString();
        }
    }

    static final class NodeTool extends Kernel.PkgTool {
        public String name() { return "node"; }
        public String capability() { return "shell"; }
        public String description() { return "跑一段 JavaScript（内嵌 Node 运行时）。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"code", "file", "timeout"}, new String[]{"string", "string", "integer"}, new String[]{"代码", "脚本路径", "超时秒"}), new String[]{}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
                        String errTools = Tools.ensure(c);
            if (errTools != null) return "错误：工具链没准备好（" + errTools + "）";
            if (!Node.available(c)) return "错误：找不到 node（" + Node.wrapper(c) + "）";
            if (!ctx.gate("shell", "node")) return ctx.denied("shell");
            String code = a.optString("code", "");
            String file = a.optString("file", "").trim();
            java.util.List<String> args = new java.util.ArrayList<>();
            File scriptFile = null;
            if (!file.isEmpty()) {
                File f = new File(file);
                if (!f.isAbsolute()) f = new File(ctx.workspace(), file);
                if (!f.isFile()) return "错误：找不到脚本 " + file;
                scriptFile = f;
                args.add(f.getAbsolutePath());
            } else if (!code.isEmpty()) {
                args.add("-e");
                args.add(code);
            } else {
                return "错误：需要 code 或 file";
            }
            // 2026-12-26（安全 Medium + 自审）：node 以前不查危险操作 —— child_process / fs.rmSync 等
            // 能绕过 sh 的不可回滚确认，Headless 定时任务里也放行。file 与 code 都扫（执行的是 file 时别漏读），
            // 读不到 / 超过 256KB 无法扫描 → fail-closed（照样要求确认）。
            String dangerSrc = "";
            boolean scanFail = false;
            if (scriptFile != null) {
                String head = Run.readHead(scriptFile, 256 * 1024);
                if (head == null || scriptFile.length() > 256 * 1024) scanFail = true;
                else dangerSrc = head;
            }
            if (!code.isEmpty()) dangerSrc = dangerSrc.isEmpty() ? code : (dangerSrc + "\n" + code);
            if (scanFail || Run.dangerousCode(dangerSrc)) {
                String shown = (scanFail ? "（脚本读取失败或超过 256KB，无法扫描危险代码）\n" : "")
                        + Run.capForConfirm(dangerSrc);
                if (!ctx.confirm("危险代码（不可回滚）", shown)) {
                    return "用户拒绝了这段脚本（命中不可回滚：执行外部命令 / 递归删除）。不要换个写法重试。";
                }
            }
            java.util.List<String> extra = new java.util.ArrayList<>();
            JSONArray argv = a.optJSONArray("args");
            if (argv != null) for (int i = 0; i < argv.length(); i++) {
                String one = argv.optString(i);
                // 自审：args 里的 --import / --require / -r 会被 node 当选项执行（绕过代码扫描），一律拒绝
                if (one != null && one.startsWith("-")) {
                    return "错误：args 不能以 - 开头（防止 --import / --require 之类选项绕过危险代码检查）";
                }
                extra.add(one);
            }
            args.addAll(extra);
            int timeout = Math.max(2000, Math.min(180_000, a.optInt("timeout_ms", 60000)));
            ProcessBuilder pb = Node.command(c, args);
            pb.directory(ctx.workspace());
            return Run.runProcess(pb, timeout, "node");
        }
    }

    static final class NpmTool extends Kernel.PkgTool {
        public String name() { return "npm"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "跑 npm（install 等子命令）。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"command", "packages", "dir"}, new String[]{"string", "array", "string"}, new String[]{"子命令", "包名数组", "目录"}), new String[]{}); }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
                        String errTools2 = Tools.ensure(c);
            if (errTools2 != null) return "错误：工具链没准备好（" + errTools2 + "）";
            if (!Node.available(c)) return "错误：找不到 node（" + Node.wrapper(c) + "）";
            if (!ctx.gate("shell", "npm")) return ctx.denied("shell");
            String errNpm = Node.ensureNpm(c);
            if (errNpm != null) return errNpm;
            File cli = Node.npmCli(c);
            if (!cli.isFile()) return "错误：npm 没有解压出来（" + cli.getAbsolutePath() + "）";
            String sub = a.optString("command", "install").trim();
            // 2026-12-26（安全 Medium）：install / ci / update / exec / run … 会下载并执行第三方包脚本
            // （= 跑别人的代码）；以前只有 net.fetch + shell 两个 AUTO 能力，Headless 里也放行。
            if (Run.dangerousNpm(sub)) {
                if (!ctx.confirm("危险代码（不可回滚）", "npm " + sub)) {
                    return "用户拒绝了 npm " + sub + "（会下载 / 执行第三方包脚本）。不要换个写法重试。";
                }
            }
            java.util.List<String> args = new java.util.ArrayList<>();
            args.add(cli.getAbsolutePath());
            args.add(sub);
            JSONArray pkgs = a.optJSONArray("packages");
            if (pkgs != null) for (int i = 0; i < pkgs.length(); i++) args.add(pkgs.optString(i));
            String dir = a.optString("dir", "").trim();
            File cwd = dir.isEmpty() ? ctx.workspace() : new File(dir);
            if (!cwd.isAbsolute()) cwd = new File(ctx.workspace(), dir);
            if (!cwd.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                cwd.mkdirs();
            }
            args.add("--no-audit");
            args.add("--no-fund");
            int timeout = Math.max(5000, Math.min(300_000, a.optInt("timeout_ms", 120000)));
            ProcessBuilder pb = Node.command(c, args);
            pb.directory(cwd);
            return Run.runProcess(pb, timeout, "npm " + sub);
        }
    }

}
