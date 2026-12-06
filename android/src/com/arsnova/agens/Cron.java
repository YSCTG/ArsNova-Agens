package com.arsnova.agens;

import java.util.Calendar;

/**
 * 五字段 cron 解析（分 时 日 月 周），对齐桌面版的定时能力。
 *
 * 桌面版的 scheduler 支持 cron / daily / weekly；安卓这边原来只有"每 N 分钟"，
 * 表达不了"工作日九点"这类需求，所以补一个最小 cron：
 *
 *   0 9 * * 1-5     工作日九点
 *   30 8 1 * *      每月一号八点半
 *   *\/15 * * * *    每 15 分钟（注意 Java 里写成 "* /15" 时不能有空格）
 *
 * 支持：`*`、数字、`a-b`、`a-b/c`、`a,b,c`、`*\/n`。
 * 不支持：秒字段、月名/星期名的英文缩写、`L`/`W`/`#` 这些扩展。
 */
public final class Cron {

    private final int[] minutes;
    private final int[] hours;
    private final int[] days;
    private final int[] months;
    private final int[] dows;      // 0=周日 … 6=周六

    private Cron(int[] mi, int[] h, int[] d, int[] mo, int[] dow) {
        minutes = mi;
        hours = h;
        days = d;
        months = mo;
        dows = dow;
    }

    /** 解析；格式不对抛 IllegalArgumentException。 */
    public static Cron parse(String expr) {
        if (expr == null) throw new IllegalArgumentException("cron 为空");
        String[] f = expr.trim().split("\\s+");
        if (f.length != 5) {
            throw new IllegalArgumentException("cron 要 5 段（分 时 日 月 周），收到 " + f.length + " 段");
        }
        return new Cron(
                field(f[0], 0, 59, "分"),
                field(f[1], 0, 23, "时"),
                field(f[2], 1, 31, "日"),
                field(f[3], 1, 12, "月"),
                dowField(f[4]));
    }

    /** 只校验表达式，不合法就抛 IllegalArgumentException。 */
    public static void check(String expr) {
        parse(expr);
    }

    private static int[] field(String spec, int lo, int hi, String label) {
        boolean[] hit = new boolean[hi + 1];
        for (String part : spec.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int step = 1;
            int slash = p.indexOf('/');
            if (slash > 0) {
                step = Integer.parseInt(p.substring(slash + 1).trim());
                p = p.substring(0, slash).trim();
                if (step <= 0) throw new IllegalArgumentException(label + " 的步长必须 > 0");
            }
            int a, b;
            if ("*".equals(p)) {
                a = lo;
                b = hi;
            } else if (p.contains("-")) {
                String[] ab = p.split("-");
                a = Integer.parseInt(ab[0].trim());
                b = Integer.parseInt(ab[1].trim());
            } else {
                a = Integer.parseInt(p);
                b = slash > 0 ? hi : a;
            }
            if (a < lo || b > hi || a > b) {
                throw new IllegalArgumentException(label + " 超出范围 " + lo + "-" + hi + "：" + part);
            }
            for (int v = a; v <= b; v += step) hit[v] = true;
        }
        int n = 0;
        for (int i = lo; i <= hi; i++) if (hit[i]) n++;
        int[] out = new int[n];
        int k = 0;
        for (int i = lo; i <= hi; i++) if (hit[i]) out[k++] = i;
        if (n == 0) throw new IllegalArgumentException(label + " 没有任何取值：" + spec);
        return out;
    }

    /** 周的 0 和 7 都表示周日。 */
    private static int[] dowField(String spec) {
        String s = spec.replace("7", "0");
        int[] raw = field(s, 0, 6, "周");
        return raw;
    }

    private static boolean has(int[] arr, int v) {
        for (int x : arr) if (x == v) return true;
        return false;
    }

    /** 这一分钟该不该触发。 */
    public boolean matches(Calendar t) {
        if (!has(minutes, t.get(Calendar.MINUTE))) return false;
        if (!has(hours, t.get(Calendar.HOUR_OF_DAY))) return false;
        if (!has(months, t.get(Calendar.MONTH) + 1)) return false;
        // cron 语义：日和周是"或"——只要一个不限制，就按另一个
        boolean anyDay = days.length == 31;
        boolean anyDow = dows.length == 7;
        boolean dayOk = has(days, t.get(Calendar.DAY_OF_MONTH));
        boolean dowOk = has(dows, t.get(Calendar.DAY_OF_WEEK) - 1);
        if (anyDay && anyDow) return true;
        if (anyDay) return dowOk;
        if (anyDow) return dayOk;
        return dayOk || dowOk;
    }

    /**
     * 下一次触发时间（毫秒）。最多往后找 366 天，找不到返回 -1。
     *
     * 逐分钟推进：一年最多 52 万次比较，几十毫秒，够用且不容易写错。
     */
    public long nextAfter(long fromMs) {
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(fromMs);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        t.add(Calendar.MINUTE, 1);
        for (int i = 0; i < 366 * 24 * 60; i++) {
            if (matches(t)) return t.getTimeInMillis();
            t.add(Calendar.MINUTE, 1);
        }
        return -1;
    }
}
