package com.arsnova.agens;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 正在跑的子进程登记表，按「发起线程」索引（H-4）。
 *
 * 为什么需要它：executeGuarded 每次工具调用起一个工作线程、每个会话一个 Agent；
 * 停止按钮 / 工具看门狗要杀的只是本会话当前工具名下的子进程。
 * 以前 Shell 只有一个 static current：Shell.run() 从不赋值（sh 的取消是空操作），
 * 并发会话还会互相误杀。
 *
 * 拆成不依赖 Android 的纯 Java 类：Shell（sh/su/runIn）、Python.run、Run.runProcess
 * 都往这里登记；PolicyVsTest 可以在 JVM 里直接断言按线程隔离的取消语义。
 */
public final class ProcRegistry {

    private ProcRegistry() {}

    private static final Map<Thread, Process> RUNNING = new ConcurrentHashMap<>();

    /** 登记当前线程正在等的子进程（覆盖该线程之前的登记）。 */
    public static void track(Process p) {
        if (p != null) RUNNING.put(Thread.currentThread(), p);
    }

    /** 撤销登记（只撤自己那把，避免把别的线程的登记删掉）。 */
    public static void untrack(Process p) {
        if (p != null) RUNNING.remove(Thread.currentThread(), p);
    }

    /** 销毁某个线程名下的子进程；返回是否真的杀了一个。其它线程的进程不受影响。 */
    public static boolean killFor(Thread t) {
        if (t == null) return false;
        Process p = RUNNING.remove(t);
        if (p == null) return false;
        try { p.destroyForcibly(); } catch (Throwable ignored) {}
        return true;
    }

    /** 销毁当前线程名下的子进程（兼容旧接口）。 */
    public static void killCurrent() {
        killFor(Thread.currentThread());
    }

    /** 当前登记数（测试 / 诊断用）。 */
    public static int size() {
        return RUNNING.size();
    }
}
