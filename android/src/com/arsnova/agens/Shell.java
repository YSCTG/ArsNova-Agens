package com.arsnova.agens;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 极小的 shell 执行器。
 *
 * 设计要点：root 不是一个"开关"，它是兑现某个能力的一种档位。
 * 只用来兑现「工作区之外的文件访问」和「解锁后的 sh 工具」。
 *
 * 2026-12-26（H-4）重写超时 / 取消：
 *   · 先登记进程（RUNNING，按发起线程），两个读线程持续排空 stdout / stderr，
 *     主线程 waitFor(timeoutMs)：以前先把 stdout 读到 EOF 再 waitFor，任何不关 stdout
 *     的命令（sleep、tail -f、本地 server）都能让超时形同虚设；stderr 超过管道容量还会死锁。
 *   · 超时 destroyForcibly；取消（Agent.cancel / executeGuarded 发现 cancelled）用
 *     killFor(工具工作线程) 精确杀掉本会话的子进程 —— 并发会话互不误杀。
 */
public final class Shell {

    public static final class Res {
        public final int code;
        public final String out;
        public final long ms;
        public Res(int code, String out, long ms) { this.code = code; this.out = out; this.ms = ms; }
    }

    private Shell() {}

    /** 单路输出最多留 8 MiB（超出部分丢弃但仍继续读，免得子进程卡在写满的管道上）。 */
    private static final int MAX_CAPTURE = 8 * 1024 * 1024;

    /**
     * 正在跑的子进程由 ProcRegistry 按「发起线程」登记：executeGuarded 每个工具调用一个线程、
     * 每个会话一个 Agent。非 Shell 起的进程（Python.run / Run.runProcess）也登记进去。
     */
    public static void track(Process p) { ProcRegistry.track(p); }

    public static void untrack(Process p) { ProcRegistry.untrack(p); }

    /** 杀掉某个线程正在等的子进程（取消 / 工具看门狗用）；其它线程的进程不受影响。 */
    public static void killFor(Thread t) { ProcRegistry.killFor(t); }

    /** 杀掉当前线程正在等的子进程（兼容旧调用方）。 */
    public static void killCurrent() { ProcRegistry.killCurrent(); }

    /** 探测 root：跑 su -c id，看 uid=0。超时按无 root 处理，绝不阻塞超过 3 秒。 */
    public static boolean hasRoot() {
        Res r = runRaw("su", "id", 3000);
        return r.code == 0 && r.out.contains("uid=0");
    }

    /** 以 root 身份执行；调用方必须已经过策略确认。 */
    public static Res runRoot(String command, long timeoutMs) {
        return runRaw("su", command, timeoutMs);
    }

    /** 以 app 身份执行（无 root 时的降级路径）。 */
    public static Res runApp(String command, long timeoutMs) {
        return exec(shArgv(command), null, timeoutMs, true);
    }

    /** 指定的工作目录 + 环境（内置工具链的 PATH 由此注入）。 */
    public static Res runIn(String workdir, String command, long timeoutMs) {
        return exec(shArgv(command), workdir, timeoutMs, true);
    }

    private static List<String> shArgv(String command) {
        List<String> argv = new ArrayList<>();
        argv.add("/system/bin/sh");
        argv.add("-c");
        argv.add(command);
        return argv;
    }

    private static Res runRaw(String suWrapper, String command, long timeoutMs) {
        List<String> argv = new ArrayList<>();
        argv.add(suWrapper);
        argv.add("-c");
        argv.add(command);
        return exec(argv, null, timeoutMs, false);
    }

    private static volatile Context appCtx;

    public static void attach(Context c) { appCtx = c.getApplicationContext(); }

    /** 每次起子进程都调用：工具链装好后会补上 PATH / LD_LIBRARY_PATH / GIT_EXEC_PATH。 */
    public static void applyEnv(ProcessBuilder pb) {
        Context c = appCtx;
        if (c != null) Tools.apply(c, pb);
    }

    /**
     * 唯一的执行实现（runApp / runIn / runRoot / hasRoot 共用）。
     * 关键：command 作为单个 argv 传入，不拼接字符串，避免引号逃逸。
     */
    private static Res exec(List<String> argv, String workdir, long timeoutMs, boolean withEnv) {
        long t0 = System.nanoTime();
        long limit = timeoutMs <= 0 ? 15000 : timeoutMs;
        Process p = null;
        Thread me = Thread.currentThread();
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            if (workdir != null) pb.directory(new java.io.File(workdir));
            if (withEnv) applyEnv(pb);
            p = pb.start();
            final Process fp = p;
            ProcRegistry.track(fp);
            Drain out = new Drain(fp.getInputStream());
            Drain err = new Drain(fp.getErrorStream());
            Thread rOut = new Thread(out, "shell-out");
            Thread rErr = new Thread(err, "shell-err");
            rOut.setDaemon(true);
            rErr.setDaemon(true);
            rOut.start();
            rErr.start();
            // 先等进程退出（读线程同时把两路管道排空）；超时截止对不关 stdout 的命令也有效
            boolean done = fp.waitFor(limit, TimeUnit.MILLISECONDS);
            if (!done) {
                ProcRegistry.killFor(me);
                try { fp.waitFor(500, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
                rOut.join(600);
                rErr.join(600);
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                return new Res(124, combine(out, err) + "\n[超时 " + limit + "ms，已终止]", ms);
            }
            rOut.join(1500);
            rErr.join(1500);
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            return new Res(fp.exitValue(), combine(out, err), ms);
        } catch (Exception e) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
            return new Res(-1, msg, ms);
        } finally {
            ProcRegistry.untrack(p);
        }
    }

    private static String combine(Drain out, Drain err) {
        String o = out.text();
        String e = err.text();
        if (e.isEmpty()) return o;
        // 旧 run() 的输出形态：stderr 非空时另起一行接在 stdout 后面
        return (o.isEmpty() || o.endsWith("\n")) ? o + e : o + "\n" + e;
    }

    /** 持续排空一路管道（不读完的话，输出多的命令会卡在写满的管道上）。 */
    private static final class Drain implements Runnable {
        private final InputStream in;
        private final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Drain(InputStream in) { this.in = in; }

        @Override public void run() {
            try (InputStream i = in) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = i.read(buf)) > 0) {
                    synchronized (this) {
                        int room = MAX_CAPTURE - bos.size();
                        if (room > 0) bos.write(buf, 0, Math.min(n, room));
                    }
                }
            } catch (Throwable ignored) {}
        }

        synchronized String text() {
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** 仅供调试：把 writer 的字节塞进进程（P0 未使用）。 */
    public static void write(OutputStream os, String s) throws Exception {
        os.write(s.getBytes(StandardCharsets.UTF_8));
        os.flush();
    }
}
