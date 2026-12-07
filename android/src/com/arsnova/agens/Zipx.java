package com.arsnova.agens;

import java.io.File;

/**
 * 解压时的路径检查。
 *
 * 直接把 zip entry 名字拼到目标目录上（new File(dir, name)）是经典 Zip Slip 原语：
 * 一个叫 "../../../data/data/…/x.so" 的条目能写到目标目录之外。
 * 我们自己打包的压缩包没问题，但下载来的工具链、导入的插件包是不可信的。
 */
public final class Zipx {

    private Zipx() {}

    /** entry 落盘后是否仍在 dir 之内。 */
    public static boolean safe(File dir, String entryName) {
        if (dir == null || entryName == null) return false;
        // 绝对路径 / 盘符开头的条目一律拒绝
        if (entryName.startsWith("/") || entryName.startsWith("\\")) return false;
        if (entryName.length() > 1 && entryName.charAt(1) == ':') return false;
        try {
            String base = dir.getCanonicalPath();
            String target = new File(dir, entryName).getCanonicalPath();
            return target.equals(base) || target.startsWith(base + File.separator);
        } catch (Throwable t) {
            return false;
        }
    }
}
