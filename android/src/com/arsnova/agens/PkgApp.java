package com.arsnova.agens;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 能力包：安卓应用与构建。
 *
 * 9 个工具，全是薄封装：`AdbCli` / `ApkBuilder` / `Game` / `Apks` 早就把活干完了，
 * Agent 里那些分支只是在中间转了一手。搬过来之后 Agent 少 80 行。
 *
 * 依赖的宿主钩子：workspace / gate / denied / onTool —— 一条新的都不用加。
 * 这说明前几轮定的 Ctx 是稳的。
 */
public final class PkgApp {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("app", "安卓应用与构建");
        p.version = "1.1";
        p.requires.add("fs");
        p.tools.add(new Adb());
        p.tools.add(new ListApps());
        p.tools.add(new Launch());
        p.tools.add(new Scaffold());
        p.tools.add(new Run());
        p.tools.add(new Build());
        p.tools.add(new Install());
        p.tools.add(new GameNew());
        p.tools.add(new GameBuild());
        Kernel.register(p);
    }

    /** app_new / app_run / app_build / game_* 共用的工作区解析。 */
    private static String wsOf(JSONObject a, Kernel.Ctx ctx) {
        String ws = a.optString("workspace", "").trim();
        if (ws.isEmpty()) {
            try { ws = Workspaces.currentDir(ctx.app()).getAbsolutePath(); } catch (Throwable ignored) {}
        }
        return ws;
    }

    static final class Adb extends Kernel.PkgTool {
        public String name() { return "adb"; }
        public String capability() { return "shell"; }
        /**
         * 按动作分能力（纯函数在 ToolPolicy.adbCapability，PolicyVsTest 直接断言）：
         * shell / import_key → adb.shell，install → pkg.install，uninstall → pkg.uninstall
         * （全部 CONFIRM + 后台硬拒）；只有 status / connect / pair 留在 shell（只建通道，不执行命令）。
         */
        @Override public String capability(JSONObject a) {
            return ToolPolicy.adbCapability(a == null ? "" : a.optString("action", "status"));
        }
        public String description() {
            return "设备内 adb（shell 身份）：status / connect / pair / install / uninstall / import_key / shell"
                    + "（install / uninstall / import_key / shell 每次都要确认）。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"action", "host", "code", "path", "command", "timeout", "package"},
                    new String[]{"string", "string", "string", "string", "string", "integer", "string"},
                    new String[]{"status/connect/pair/install/uninstall/import_key/shell",
                            "host:port", "配对码", "本地路径", "要执行的命令", "超时毫秒", "包名（uninstall 用）"}),
                    new String[]{"action"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String act = a.optString("action", "status").trim();
            if ("status".equals(act)) return AdbCli.status(ctx.app());
            if ("connect".equals(act)) return AdbCli.connect(ctx.app(), a.optString("host", ""));
            if ("pair".equals(act)) return AdbCli.pair(ctx.app(), a.optString("host", ""), a.optString("code", ""));
            if ("install".equals(act)) return AdbCli.install(ctx.app(), a.optString("path", ""));
            if ("uninstall".equals(act)) return AdbCli.uninstall(ctx.app(), a.optString("package", ""));
            if ("import_key".equals(act)) return AdbCli.importKey(ctx.app(), a.optString("path", ""));
            if ("shell".equals(act)) return AdbCli.shell(ctx.app(), a.optString("command", ""), a.optInt("timeout", 20000));
            return "错误：action 只能是 status / connect / pair / install / uninstall / import_key / shell";
        }
    }

    static final class ListApps extends Kernel.PkgTool {
        public String name() { return "app_list"; }
        public String capability() { return "app.list"; }
        public String description() { return "列出已安装应用（可按名字或包名过滤）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"query"}, new String[]{"string"}, new String[]{"过滤词，可空"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String query = a.optString("query", "");
            if (!ctx.gate("app.list", "query=" + query)) return ctx.denied("app.list");
            ctx.onTool("app_list", query.isEmpty() ? "" : query);
            PackageManager pm = ctx.app().getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            List<String> lines = new ArrayList<>();
            String q = query.toLowerCase();
            for (ApplicationInfo ai : apps) {
                String label;
                try { label = String.valueOf(pm.getApplicationLabel(ai)); }
                catch (Exception e) { label = ai.packageName; }
                boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                if (!q.isEmpty() && !label.toLowerCase().contains(q)
                        && !ai.packageName.toLowerCase().contains(q)) continue;
                lines.add((system ? "· " : "* ") + label + "  " + ai.packageName);
                if (lines.size() >= 120) break;
            }
            if (lines.isEmpty()) return "没有匹配的应用。";
            StringBuilder sb = new StringBuilder("已安装应用（* 用户应用，· 系统应用）：\n");
            for (String s : lines) sb.append(s).append('\n');
            return sb.toString();
        }
    }

    static final class Launch extends Kernel.PkgTool {
        public String name() { return "app_launch"; }
        public String capability() { return "app.launch"; }
        public String description() { return "按包名启动一个应用。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"package"}, new String[]{"string"}, new String[]{"包名，如 com.tencent.mm"}),
                    new String[]{"package"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String pkg = a.optString("package", "");
            if (!ctx.gate("app.launch", pkg)) return ctx.denied("app.launch");
            ctx.onTool("app_launch", pkg);
            try {
                Intent i = ctx.app().getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) return "错误：找不到可启动的入口：" + pkg + "（可能不是可选启动的应用）";
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.app().startActivity(i);
                return "已请求启动 " + pkg + "。稍等一秒再 ui_dump 看它起来了没有。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }
    }

    static final class Scaffold extends Kernel.PkgTool {
        public String name() { return "app_new"; }
        public String capability() { return "fs.write"; }
        public String description() { return "在工作区里生成一个安卓 app 工程骨架。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "workspace"}, new String[]{"string", "string"},
                    new String[]{"工程名", "工作区路径，默认当前"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return ApkBuilder.scaffold(ctx.app(), wsOf(a, ctx), a.optString("name", "myapp"));
        }
    }

    static final class Run extends Kernel.PkgTool {
        public String name() { return "app_run"; }
        /** 它会经 AdbCli.install 静默装 APK —— 按安装应用（pkg.install，CONFIRM + 后台硬拒）过闸。 */
        public String capability() { return "pkg.install"; }
        public String description() { return "编译并安装运行工作区里的 app 工程。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "workspace"}, new String[]{"string", "string"},
                    new String[]{"工程名", "工作区路径"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return ApkBuilder.runApp(ctx.app(), wsOf(a, ctx), a.optString("name", "myapp"));
        }
    }

    static final class Build extends Kernel.PkgTool {
        public String name() { return "app_build"; }
        public String capability() { return "fs.write"; }
        public String description() { return "只编译，不安装（几十秒，别在 UI 线程等）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "workspace"}, new String[]{"string", "string"},
                    new String[]{"工程名", "工作区路径"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return ApkBuilder.build(ctx.app(), wsOf(a, ctx), a.optString("name", "myapp"));
        }
    }

    static final class Install extends Kernel.PkgTool {
        public String name() { return "apk_install"; }
        /** 安装应用：pkg.install（CONFIRM + 后台硬拒），不再挂在 AUTO 的 app.launch 上。 */
        public String capability() { return "pkg.install"; }
        public String description() { return "把工作区里的 .apk 交给系统安装器（用户要点确认）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"}, new String[]{"apk 路径"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path";
            File apk = new File(rel);
            if (!apk.isAbsolute()) apk = new File(ctx.workspace(), rel);
            if (!apk.isFile()) return "错误：找不到 " + rel;
            if (!apk.getName().toLowerCase().endsWith(".apk")) return "错误：不是 .apk 文件";
            String err = Apks.install(ctx.app(), apk);
            ctx.onTool("apk_install", apk.getName());
            return err == null
                    ? "已调用系统安装器，请在弹窗里点「安装」（约 "
                      + (apk.length() / 1024 / 1024) + " MB）。装完可以用 app_list 确认。"
                    : err;
        }
    }

    static final class GameNew extends Kernel.PkgTool {
        public String name() { return "game_new"; }
        public String capability() { return "fs.write"; }
        public String description() { return "生成一个单文件游戏工程骨架。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "workspace"}, new String[]{"string", "string"},
                    new String[]{"游戏名", "工作区路径"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return Game.scaffold(ctx.app(), wsOf(a, ctx), a.optString("name", "game"));
        }
    }

    static final class GameBuild extends Kernel.PkgTool {
        public String name() { return "game_build"; }
        public String capability() { return "fs.write"; }
        public String description() { return "把单文件游戏打成 apk。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "workspace"}, new String[]{"string", "string"},
                    new String[]{"游戏名", "工作区路径"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return Game.buildSingle(wsOf(a, ctx), a.optString("name", "game"));
        }
    }
}
