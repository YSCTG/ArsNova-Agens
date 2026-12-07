package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Node.js 运行时 + npm。
 *
 * **Node 本体不重复打包**：`assets/tools.zip` 里已经带了 Termux 的 aarch64 node（含全部依赖库），
 * 解到 files/tools/ 下，`tools/wrap/node` 是自动生成的 wrapper（设好 LD_LIBRARY_PATH 再 exec）。
 * 这里只补两件它没有的东西：
 *  1. **npm**（assets/npm_site.zip，约 4 MB）——Termux 把 npm 拆成独立包，tools.zip 里没有；
 *  2. **CA 证书**（assets/cacert.pem）——否则 npm 联网会报 unable to get local issuer certificate。
 *
 * 走过的弯路（记下来免得再犯）：一开始我以为手机上没有 Node，从 Termux 仓库拉了
 * node + libicu 等依赖（95 MB）打进 APK，装上去才发现 tools.zip 里早就有了。
 */
public final class Node {

    private Node() {}

    /** tools/wrap/node 这个 wrapper（由 Tools 生成）。 */
    public static File wrapper(Context c) {
        return new File(new File(Tools.dir(c), "wrap"), "node");
    }

    public static boolean available(Context c) {
        File w = wrapper(c);
        return w.isFile() && w.canExecute();
    }

    public static File home(Context c) {
        File h = new File(c.getFilesDir(), "nodehome");
        if (!h.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            h.mkdirs();
        }
        return h;
    }

    public static File npmDir(Context c) {
        return new File(c.getFilesDir(), "npm");
    }

    public static File npmCli(Context c) {
        return new File(npmDir(c), "npm/bin/npm-cli.js");
    }

    /** 首次调用解压 npm（幂等，靠标记文件）。 */
    public static synchronized String ensureNpm(Context c) {
        File mark = new File(c.getFilesDir(), "npm.ok");
        if (mark.isFile() && npmCli(c).isFile()) return null;
        File dir = npmDir(c);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try {
            InputStream raw = c.getAssets().open("npm_site.zip");
            ZipInputStream zip = new ZipInputStream(raw);
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zip.getNextEntry()) != null) {
                if (!Zipx.safe(dir, e.getName())) continue;
                File out = new File(dir, e.getName());
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                FileOutputStream os = new FileOutputStream(out);
                int n;
                while ((n = zip.read(buf)) > 0) os.write(buf, 0, n);
                os.close();
                zip.closeEntry();
            }
            zip.close();
            FileOutputStream m = new FileOutputStream(mark);
            m.write("ok".getBytes());
            m.close();
            return null;
        } catch (Exception ex) {
            return "解压 npm 失败：" + ex.getMessage();
        }
    }

    public static File cacert(Context c) {
        File pem = new File(c.getFilesDir(), "cacert.pem");
        if (pem.isFile() && pem.length() > 1000) return pem;
        try {
            InputStream in = c.getAssets().open("cacert.pem");
            FileOutputStream out = new FileOutputStream(pem);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
        } catch (Exception ignored) {}
        return pem;
    }

    /**
     * 组装 node 命令。
     *
     * 通过 wrapper 执行，所以不需要自己设 LD_LIBRARY_PATH（wrapper 里已经设了）；
     * 这里只补 npm 相关的环境变量。
     */
    public static ProcessBuilder command(Context c, List<String> args) {
        List<String> cmd = new ArrayList<>();
        cmd.add(wrapper(c).getAbsolutePath());
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("HOME", home(c).getAbsolutePath());
        pb.environment().put("TMPDIR", c.getCacheDir().getAbsolutePath());
        File pem = cacert(c);
        if (pem.isFile()) {
            pb.environment().put("SSL_CERT_FILE", pem.getAbsolutePath());
            pb.environment().put("NODE_EXTRA_CA_CERTS", pem.getAbsolutePath());
        }
        File npm = npmDir(c);
        if (npm.isDirectory()) {
            pb.environment().put("NODE_PATH", new File(npm, "npm/node_modules").getAbsolutePath());
        }
        return pb;
    }
}
