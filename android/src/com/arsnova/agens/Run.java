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

    public static String runProcess(ProcessBuilder pb, int timeoutMs, String label) {
        StringBuilder sb = new StringBuilder();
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
                        while ((line = br.readLine()) != null) {
                            buf.append(line).append('\n');
                            if (buf.length() > 60000) break;   // 别把上下文撑爆
                        }
                    } catch (Throwable ignored) {}
                }
            });
            reader.start();
            boolean done = proc.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!done) {
                proc.destroyForcibly();
                return "（" + label + " 超时 " + (timeoutMs / 1000) + " 秒，已终止）\n" + sb;
            }
            reader.join(2000);
            String out = sb.toString().trim();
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
        return false;
    }
}
