package com.arsnova.agens;

import android.content.Context;

import java.io.File;

/**
 * 进程与下载的公共工具。
 *
 * 为什么要有它：`sh` / `node` / `npm` / `py_install` 这些工具过去直接调 Agent 的私有方法，
 * 于是能力包搬不动它们——包里没有那些方法。
 * 把这些"宿主基础能力"提出来，控制台那一族才有地方落脚。
 *
 * 三个方法都是纯函数式的（不碰 gate、不碰 listener），所以搬起来零风险。
 */
public final class Run {

    private Run() {}

    private static final String[] DANGEROUS = {
            // 删根：rm [任意选项…] /（选项含 -rf、--no-preserve-root、-- 等）
            "(?i)\\brm\\s+(?:-[a-zA-Z-]+\\s+)*/(\\s|$|\\*)",
            // 共享存储 / 系统分区上的递归删除也算不可回滚（F40）。相对路径的 rm -rf build/ 不在此列，不打扰日常清理。
            // 2026-12-26 自审补齐：选项可以是 -r -f、--recursive --force、--no-preserve-root、-- 等任意组合，
            // 以前只认「-rf 紧挨路径」，`rm -rf -- /sdcard/x` / `rm -rf --no-preserve-root /sdcard/x` 都漏了。
            "(?i)\\brm\\s+(?:(?:-[a-zA-Z-]*[rf]|--(?:recursive|force))[a-zA-Z-]*\\s+|--\\s+)+/(?:sdcard|storage|data|system|vendor|product|odm|mnt|etc|persist)(/|\\s|$)",
            // find /sdcard/… -delete 等价于递归删除（自审补齐）
            "(?i)\\bfind\\s+/(?:sdcard|storage|data|system|vendor|product|odm|mnt|etc|persist)?(/|\\s)[^\\n]*\\s-delete\\b",
            "(?i)\\bmkfs\\.", "(?i)\\bdd\\b.*of=/dev/",
            "(?i)\\bpm\\s+uninstall\\b", "(?i)\\bpm\\s+clear\\b",
            "(?i)\\bam\\s+force-stop\\s+com\\.android", "(?i)\\breboot\\b",
            "(?i)factory_reset", "(?i)\\bsettings\\s+put\\s+secure\\b",
            "(?i)\\bsu\\s+-c\\b.*\\brm\\b",
    };

    /**
     * 2026-12-26（安全 Medium）：python / node / workflow_script 的「危险代码」判定 ——
     * 与 sh 的 dangerousCommand 同一套语义：命中就在执行前要一次「危险命令（不可回滚）」确认
     * （Headless / 后台会话里确认必被拒；自动模式也照问；前台用户说「删/清理」可按命令族放行）。
     * 只认高信号模式：起外部进程（os.system / subprocess / child_process…）与递归删除
     * （shutil.rmtree / rmSync / rimraf…）。普通读写、计算不在此列，不打扰日常任务。
     */
    private static final String[] DANGEROUS_CODE = {
            // Python：起外部进程（含 from-import / import as / __import__ / importlib 这些常见别名写法）
            "(?i)\\bos\\.system\\b", "(?i)\\bos\\.popen\\b", "(?i)\\bsubprocess\\b",
            "(?i)\\bos\\.(?:exec|spawn|posix_spawn)[a-z0-9_]*\\b", "(?i)\\bpty\\.spawn\\b",
            "(?i)\\bfrom\\s+os\\s+import\\b", "(?i)\\bimport\\s+os\\s+as\\b",
            "(?i)__import__\\s*\\(", "(?i)\\bimportlib\\.import_module\\b",
            // Python：递归删除（简单相对字面量如 rmtree('build') 放行，和 sh 的 rm -rf build/ 对齐）
            "(?i)\\b[a-z_][\\w]*\\.rmtree\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)(?<![\\w.])rmtree\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)\\b[a-z_][\\w]*\\.removedirs\\b",
            // Node / JS：child_process 系列
            "(?i)\\bchild_process\\b", "(?i)\\bexecSync\\b", "(?i)\\bexecFileSync\\b", "(?i)\\bspawnSync\\b",
            // Node / JS：递归删除（同样放行简单相对字面量；覆盖 fs.rm / require('fs').rm / 解构 rm(…, {recursive})）
            "(?i)\\brmSync\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)\\brmdirSync\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)\\brimraf\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)['\"](?:node:)?fs(?:/promises)?['\"]\\s*\\)\\s*\\.\\s*(?:promises\\s*\\.\\s*)?(?:rm|rmdir)(?:Sync)?\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)\\bfs\\.(?:promises\\.)?(?:rm|rmdir)(?:Sync)?\\s*\\(\\s*(?!['\"][\\w.-]+['\"])",
            "(?i)\\brm\\s*\\(\\s*(?!['\"][\\w.-]+['\"])['\"][^'\"]{1,300}['\"]\\s*,\\s*\\{[^}]*\\brecursive\\b",
    };

    public static boolean dangerousCode(String code) {
        if (code == null || code.isEmpty()) return false;
        // 整行注释（# / //）先剔掉：注释里写着「不用 subprocess」不该弹确认框（自审发现）
        StringBuilder sb = new StringBuilder(code.length());
        for (String line : code.split("\n", -1)) {
            String t = line.trim();
            if (t.startsWith("#") || t.startsWith("//")) continue;
            sb.append(line).append('\n');
        }
        String src = sb.toString();
        for (String p : DANGEROUS_CODE) {
            try {
                if (java.util.regex.Pattern.compile("(?s).*" + p + ".*").matcher(src).matches()) return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    /**
     * npm 子命令会不会执行包里的脚本 / 装第三方包 / 下载并运行别人写的代码：
     * 2026-12-26（自审）：npm 会把别名与唯一前缀缩写展开（inst→install、t→test、cit、i、x、init/create→npx），
     * 枚举危险名单一定会漏 —— 反过来只放行明确的只读子命令，其余一律要一次不可回滚确认。
     */
    public static boolean dangerousNpm(String sub) {
        if (sub == null) return true;
        String s = sub.trim().toLowerCase(java.util.Locale.US);
        if (s.isEmpty()) return true;
        for (String safe : new String[]{"ls", "list", "ll", "la", "view", "info", "show", "v", "version",
                "help", "root", "prefix", "bin", "docs", "home", "search", "s", "outdated", "audit",
                "pack", "whoami", "ping", "why", "explain", "repo", "bugs", "doctor", "query"}) {
            if (s.equals(safe)) return false;
        }
        return true;
    }

    /**
     * 通过 sh 内联执行 python / node 代码（`node -e …`、`python3 -c …`）：dangerousCommand 只认识 shell
     * 命令文本，`sh node -e "require('fs').rmSync('/sdcard/…')"` 能绕过 M4 的确认（自审发现）。
     * 命中危险代码模式且命令行里确实在跑内联解释器 → 算危险命令。
     */
    public static boolean dangerousInline(String cmd) {
        if (cmd == null || cmd.isEmpty()) return false;
        if (!dangerousCode(cmd)) return false;
        try {
            return java.util.regex.Pattern.compile(
                    "(?i)\\b(?:node|nodejs|python3?|deno|bun)\\b[^\\n]*?(?:\\s-(?:e|c|p)\\b|--eval\\b|--print\\b)")
                    .matcher(cmd).find();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 确认框 / 审计里显示的代码最多 4000 字符（完整代码可能很长）。只影响展示，不影响执行。 */
    public static String capForConfirm(String code) {
        if (code == null) return "";
        return code.length() > 4000 ? code.substring(0, 4000) + "\n…" : code;
    }

    /** 读文件开头最多 max 字节（判断脚本危险用；读不到返回 null —— 调用方要 fail-closed）。 */
    public static String readHead(File f, int max) {
        if (f == null || !f.isFile()) return null;
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[Math.max(1, Math.min(max, 1024 * 1024))];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    public static String runProcess(ProcessBuilder pb, int timeoutMs, String label) {
        final StringBuilder sb = new StringBuilder();
        final boolean[] cut = { false };
        Process proc = null;
        try {
            proc = pb.start();
            ProcRegistry.track(proc);   // 登记给取消路径（H-4：node / npm / workflow_script 也能被停止键掐掉）
            final Process p = proc;
            final StringBuilder buf = sb;
            Thread reader = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        java.io.BufferedReader br = new java.io.BufferedReader(
                                new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                        String line;
                        // 2026-12-26（代码 Medium）：超过 60000 字符后以前直接 break 弃读，子进程写满管道
                        // 就永久阻塞、被误判成超时强杀。现在继续 drain，只是不再往 buf 里追加（保留前 60000 字符）。
                        while ((line = br.readLine()) != null) {
                            synchronized (buf) {
                                if (buf.length() <= 60000) buf.append(line).append('\n');
                                else cut[0] = true;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
            reader.start();
            boolean done = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!done) {
                proc.destroyForcibly();
                String pre;
                synchronized (buf) { pre = buf.toString(); }
                return "（" + label + " 超时 " + (timeoutMs / 1000) + " 秒，已终止）\n" + pre;
            }
            reader.join(2000);
            String out;
            boolean wasCut;
            synchronized (buf) { out = buf.toString(); wasCut = cut[0]; }
            if (wasCut) out = out + "\n…（输出超过 60000 字符，余下已截断）";
            out = out.trim();
            if (out.isEmpty()) out = "（无输出，退出码 " + proc.exitValue() + "）";
            return out;
        } catch (Exception e) {
            return "错误：启动失败 " + e.getMessage();
        } finally {
            ProcRegistry.untrack(proc);
            if (proc != null && proc.isAlive()) proc.destroyForcibly();
        }
    }

    public static byte[] downloadBytes(String url) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "ArsNovaAgens");
            if (c.getResponseCode() >= 400) return null;
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 40 * 1024 * 1024) break;   // 40 MB 上限
            }
            in.close();
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static boolean dangerousCommand(String cmd) {
        if (cmd == null) return false;
        // 先去掉引号再匹配：`rm -rf "/sdcard/Download"` 与 `rm -rf /sdcard/Download` 是同一条命令
        // （自审发现带引号的写法会绕过原来的正则）。只影响匹配，不影响实际执行的原字符串。
        String flat = cmd.replace("\"", "").replace("'", "");
        for (String p : DANGEROUS) {
            try {
                if (java.util.regex.Pattern.compile("(?s).*" + p + ".*").matcher(flat).matches()) return true;
            } catch (Exception ignored) {}
        }
        // sh 里内联跑 node -e / python -c 的危险代码（原串带引号，别用 flat 判断）
        return dangerousInline(cmd);
    }
}
