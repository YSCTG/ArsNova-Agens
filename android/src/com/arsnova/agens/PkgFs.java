package com.arsnova.agens;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 能力包：文件。
 *
 * 第一批真正搬进内核的**实现**（不只是登记归属）：
 * 这 8 个方法的代码已经从 Agent 里剪出来，放在这里。
 * Agent 不再知道 fs_read 怎么读文件，它只知道"问内核要工具"。
 */
public final class PkgFs {

    public static final int READ_LIMIT = 200;
    public static final int READ_MAX_BYTES = 64 * 1024;

    private PkgFs() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("fs", "文件");
        p.version = "1.2";
        p.tools.add(new Read());
        p.tools.add(new Write());
        p.tools.add(new Edit());
        p.tools.add(new Restore());
        p.tools.add(new ListDir());
        p.tools.add(new Glob());
        p.tools.add(new Grep());
        p.tools.add(new ClipRead());
        p.tools.add(new ClipWrite());
        Kernel.register(p);
    }

    // ===================== 检查点（改之前留档，能回滚） =====================
    //
    // 没别的机制兜底时，一次写错就只能靠 git；手机上很多目录根本没有 git。
    // 这里在每次 fs_write / fs_edit 之前把原文件复制一份，index.tsv 记一行，
    // 再用 fs_restore 还原。存不下就不存（宁可不备份，也不让写文件失败）。

    private static final int CP_MAX = 100;                          // 最多留多少份
    private static final long CP_MAX_BYTES = 4L * 1024 * 1024;      // 超过这个大小不留档

    private static File cpDir(Kernel.Ctx ctx) {
        File d = new File(ctx.app().getFilesDir(), "checkpoints");
        if (!d.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
        return d;
    }

    private static File cpIndex(Kernel.Ctx ctx) {
        return new File(cpDir(ctx), "index.tsv");
    }

    /** 改文件之前留档。任何失败都吞掉：备份不该挡住主操作。 */
    private static void snapshot(Kernel.Ctx ctx, File f, String tool) {
        try {
            if (f == null || !f.isFile()) return;              // 新文件没有旧内容
            long size = f.length();
            if (size > CP_MAX_BYTES) return;                   // 太大不存
            long ms = System.currentTimeMillis();
            String stored = ms + "_" + f.getName();
            copy(f, new File(cpDir(ctx), stored));
            FileOutputStream idx = new FileOutputStream(cpIndex(ctx), true);
            idx.write((ms + "\t" + tool + "\t" + f.getAbsolutePath() + "\t"
                    + stored + "\t" + size + "\n").getBytes(StandardCharsets.UTF_8));
            idx.close();
            prune(ctx);
        } catch (Throwable ignored) {}
    }

    /** 只留最近 CP_MAX 份。 */
    private static void prune(Kernel.Ctx ctx) {
        try {
            File idx = cpIndex(ctx);
            if (!idx.isFile()) return;
            List<String> lines = new ArrayList<>();
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(idx), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) if (!line.trim().isEmpty()) lines.add(line);
            r.close();
            if (lines.size() <= CP_MAX) return;
            int drop = lines.size() - CP_MAX;
            for (int i = 0; i < drop; i++) {
                String[] c = lines.get(i).split("\t");
                if (c.length >= 4) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(cpDir(ctx), c[3]).delete();
                }
            }
            FileOutputStream fo = new FileOutputStream(idx);
            for (int i = drop; i < lines.size(); i++) {
                fo.write((lines.get(i) + "\n").getBytes(StandardCharsets.UTF_8));
            }
            fo.close();
        } catch (Throwable ignored) {}
    }

    private static void copy(File from, File to) throws Exception {
        File parent = to.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        FileInputStream in = new FileInputStream(from);
        FileOutputStream out = new FileOutputStream(to);
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
        out.close();
        in.close();
    }

    private static String stamp(String ms) {
        try {
            return new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date(Long.parseLong(ms.trim())));
        } catch (Throwable t) {
            return ms;
        }
    }

    private static String fsRestore(Kernel.Ctx ctx, String path, String id, boolean list) {
        File idx = cpIndex(ctx);
        if (!idx.isFile()) return "（还没有检查点：每次 fs_write / fs_edit 之前都会自动留一份）";
        List<String[]> rows = new ArrayList<>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(idx), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                String[] c = line.split("\t");
                if (c.length >= 5) rows.add(c);
            }
            r.close();
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
        if (rows.isEmpty()) return "（检查点目录是空的）";

        if (list || (path.trim().isEmpty() && id.trim().isEmpty())) {
            int from = Math.max(0, rows.size() - 10);
            StringBuilder sb = new StringBuilder("最近 " + (rows.size() - from) + " 个检查点（id / 时间 / 字节 / 文件）：\n");
            for (int i = rows.size() - 1; i >= from; i--) {
                String[] c = rows.get(i);
                sb.append("- ").append(c[0]).append("  ").append(stamp(c[0])).append("  ")
                        .append(c[4]).append(" B  ").append(c[2]).append("\n");
            }
            sb.append("还原：fs_restore path=…（取最新一版）或 fs_restore id=…（指定版本）");
            return sb.toString();
        }

        File target = path.trim().isEmpty() ? null : resolve(ctx, path);
        int pick = -1;
        for (int i = rows.size() - 1; i >= 0; i--) {
            String[] c = rows.get(i);
            if (!id.trim().isEmpty() && id.trim().equals(c[0])) { pick = i; break; }
            if (id.trim().isEmpty() && target != null && target.getAbsolutePath().equals(c[2])) { pick = i; break; }
        }
        if (pick < 0) return "错误：没找到匹配的检查点（不给参数调用可以先看列表）。";
        String[] c = rows.get(pick);
        if (!ctx.gate("fs.write", "restore " + c[2])) return ctx.denied("fs.write");
        File src = new File(cpDir(ctx), c[3]);
        if (!src.isFile()) return "错误：备份文件不见了：" + c[3];
        try {
            copy(src, new File(c[2]));
            ctx.onTool("fs_restore", c[2]);
            return "已还原 " + c[2] + "（来自 " + stamp(c[0]) + " 的检查点 " + c[0] + "）";
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
    }

    static final class Restore extends Kernel.PkgTool {
        public String name() { return "fs_restore"; }
        public String capability() { return "fs.write"; }
        public String description() { return "回滚文件：不给参数列出最近的检查点；path=… 还原该文件最新一版；id=… 还原指定版本。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "id", "list"},
                    new String[]{"string", "string", "boolean"},
                    new String[]{"要还原的文件路径", "检查点 id（列表第一列）", "true = 只列不还原"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsRestore(ctx, a.optString("path", ""), a.optString("id", ""), a.optBoolean("list", false));
        }
    }

    /** 路径解析：相对路径永远落在工作区里。 */
    public static File resolve(Kernel.Ctx ctx, String path) {
        if (path == null || path.isEmpty() || ".".equals(path.trim())) return ctx.workspace();
        File f = new File(path);
        return f.isAbsolute() ? f : new File(ctx.workspace(), path);
    }


    // ===================== 工具外壳 =====================

    static final class Read extends Kernel.PkgTool {
        public String name() { return "fs_read"; }
        public String capability() { return "fs.read"; }
        public String description() { return "读文件，带行号与 offset/limit 分页；单行过长会截断。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "offset", "limit"},
                    new String[]{"string", "integer", "integer"},
                    new String[]{"文件路径", "起始行，1 起", "最多读多少行"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsRead(ctx, a.optString("path", ""), a.optInt("offset", 1), a.optInt("limit", READ_LIMIT));
        }
    }

    static final class Write extends Kernel.PkgTool {
        public String name() { return "fs_write"; }
        public String capability() { return "fs.write"; }
        public String description() { return "写文件（覆盖），自动建父目录。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "content"},
                    new String[]{"string", "string"},
                    new String[]{"文件路径", "完整内容"}),
                    new String[]{"path", "content"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsWrite(ctx, a.optString("path", ""), a.optString("content", ""));
        }
    }

    static final class Edit extends Kernel.PkgTool {
        public String name() { return "fs_edit"; }
        public String capability() { return "fs.write"; }
        public String description() { return "定点替换文件里的一段原文；原文必须唯一命中。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "old", "new"},
                    new String[]{"string", "string", "string"},
                    new String[]{"文件路径", "要被替换的原文", "替换成什么"}),
                    new String[]{"path", "old", "new"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsEdit(ctx, a.optString("path", ""), a.optString("old", ""), a.optString("new", ""));
        }
    }

    static final class ListDir extends Kernel.PkgTool {
        public String name() { return "fs_list"; }
        public String capability() { return "fs.read"; }
        public String description() { return "列目录（d/文件前缀，带大小）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"}, new String[]{"目录，默认工作区"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsList(ctx, a.optString("path", ""));
        }
    }

    static final class Glob extends Kernel.PkgTool {
        public String name() { return "fs_glob"; }
        public String capability() { return "fs.read"; }
        public String description() { return "按 glob 找文件（** 递归）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"pattern", "path"},
                    new String[]{"string", "string"},
                    new String[]{"如 **/*.java", "搜索起点，默认工作区"}),
                    new String[]{"pattern"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsGlob(ctx, a.optString("pattern", ""), a.optString("path", ""));
        }
    }

    static final class Grep extends Kernel.PkgTool {
        public String name() { return "fs_grep"; }
        public String capability() { return "fs.read"; }
        public String description() { return "按正则搜文件内容，返回命中的行。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"pattern", "path", "include"},
                    new String[]{"string", "string", "string"},
                    new String[]{"正则", "搜索起点", "只搜匹配的文件名，如 *.md"}),
                    new String[]{"pattern"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return fsGrep(ctx, a.optString("pattern", ""), a.optString("path", ""), a.optString("include", ""));
        }
    }

    static final class ClipRead extends Kernel.PkgTool {
        public String name() { return "clip_read"; }
        public String capability() { return "clip.read"; }   // 和实现里过闸的能力一致
        public String description() { return "读系统剪贴板。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return clipRead(ctx);
        }
    }

    static final class ClipWrite extends Kernel.PkgTool {
        public String name() { return "clip_write"; }
        public String capability() { return "clip.write"; }  // 和实现里过闸的能力一致
        public String description() { return "写系统剪贴板。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"text"}, new String[]{"string"}, new String[]{"要复制的文字"}),
                    new String[]{"text"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return clipWrite(ctx, a.optString("text", ""));
        }
    }

    // ===================== 实现（从 Agent 搬来） =====================

    private static String fsList(Kernel.Ctx ctx, String path) {
        File dir = resolve(ctx, path == null || path.isEmpty() ? "." : path);
        if (!ctx.gate("fs.read", "list " + dir.getAbsolutePath())) return ctx.denied("fs.read");
        ctx.onTool("fs_list", dir.getAbsolutePath());
        File[] list = dir.listFiles();
        if (list == null) return "错误：不是目录或不可读：" + dir.getAbsolutePath();
        Arrays.sort(list, new Comparator<File>() {
            @Override public int compare(File x, File y) { return x.getName().compareToIgnoreCase(y.getName()); }
        });
        StringBuilder sb = new StringBuilder();
        sb.append(dir.getAbsolutePath()).append("  (").append(list.length).append(" 项)\n");
        int n = 0;
        for (File f : list) {
            if (n++ >= 200) { sb.append("… 已截断，共 ").append(list.length).append(" 项\n"); break; }
            sb.append(f.isDirectory() ? "d " : "- ").append(f.getName());
            if (f.isFile()) sb.append("  ").append(f.length()).append("B");
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String fsRead(Kernel.Ctx ctx, String path, int offset, int limit) {
        File f = resolve(ctx, path);
        if (!ctx.gate("fs.read", "read " + f.getAbsolutePath())) return ctx.denied("fs.read");
        ctx.onTool("fs_read", f.getAbsolutePath() + " @" + offset);
        if (!f.isFile()) return "错误：不是文件：" + f.getAbsolutePath();
        if (offset < 1) offset = 1;
        if (limit <= 0 || limit > 2000) limit = READ_LIMIT;
        StringBuilder sb = new StringBuilder();
        long consumed = 0;
        int lineNo = 0, emitted = 0;
        try {
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                lineNo++;
                if (lineNo < offset) continue;
                if (emitted >= limit) break;
                consumed += line.length() + 1;
                if (consumed > READ_MAX_BYTES) { sb.append("… 已达单次上限，请用 offset ").append(lineNo).append(" 继续\n"); break; }
                // 单行太长（压缩过的 JS/JSON 常见）时截断这一行：
                // 整行进上下文等于一次把预算烧光，而且对模型也没用。
                if (line.length() > 2000) {
                    sb.append(lineNo).append('\t').append(line, 0, 2000)
                      .append("…（本行共 ").append(line.length()).append(" 字符，已截断）\n");
                } else {
                    sb.append(lineNo).append('\t').append(line).append('\n');
                }
                emitted++;
            }
            r.close();
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
        if (emitted == 0) return "（偏移 " + offset + " 之后没有内容，文件共 " + lineNo + " 行）";
        if (lineNo > offset + emitted - 1) {
            sb.append("…（文件共 ").append(lineNo).append(" 行，还有 ")
              .append(lineNo - (offset + emitted - 1)).append(" 行未读，用 offset ")
              .append(offset + emitted).append(" 继续）\n");
        }
        return sb.toString();
    }

    private static String fsGlob(Kernel.Ctx ctx, String pattern, String path) {
        if (pattern == null || pattern.isEmpty()) return "错误：空 pattern";
        File base = resolve(ctx, path == null || path.isEmpty() ? "." : path);
        if (!base.isDirectory()) return "错误：不是目录：" + base.getAbsolutePath();
        if (!ctx.gate("fs.read", "glob " + pattern)) return ctx.denied("fs.read");
        ctx.onTool("fs_glob", pattern);

        java.util.regex.Pattern re = globToRegex(pattern);
        java.util.List<File> all = new java.util.ArrayList<>();
        walkFiles(base, all, 5000);

        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (File f : all) {
            String r = rel(base, f);
            if (!re.matcher(r).matches() && !re.matcher(f.getName()).matches()) continue;
            n++;
            if (n <= 200) sb.append(r).append("  ").append(f.length()).append("B\n");
        }
        if (n == 0) return "没有匹配 " + pattern + "（扫了 " + all.size() + " 个文件）";
        return "匹配 " + n + " 个" + (n > 200 ? "（只列前 200）" : "") + "：\n" + sb;
    }

    private static String fsGrep(Kernel.Ctx ctx, String pattern, String path, String include) {
        if (pattern == null || pattern.isEmpty()) return "错误：空正则";
        File base = resolve(ctx, path == null || path.isEmpty() ? "." : path);
        if (!base.isDirectory()) return "错误：不是目录：" + base.getAbsolutePath();
        if (!ctx.gate("fs.read", "grep " + pattern)) return ctx.denied("fs.read");
        ctx.onTool("fs_grep", pattern);

        java.util.regex.Pattern re;
        try {
            re = java.util.regex.Pattern.compile(pattern);
        } catch (Exception e) {
            return "错误：正则不合法：" + e.getMessage();
        }
        java.util.regex.Pattern inc = (include == null || include.isEmpty())
                ? null : globToRegex(include);

        java.util.List<File> all = new java.util.ArrayList<>();
        walkFiles(base, all, 5000);

        StringBuilder sb = new StringBuilder();
        int hits = 0;
        for (File f : all) {
            if (hits >= 100) break;
            if (inc != null && !inc.matcher(f.getName()).matches() && !inc.matcher(rel(base, f)).matches()) continue;
            if (f.length() > 512 * 1024) continue;      // 大文件跳过，别把上下文撑爆
            try {
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
                String line;
                int no = 0;
                while ((line = r.readLine()) != null) {
                    no++;
                    if (!re.matcher(line).find()) continue;
                    String t = line.length() > 160 ? line.substring(0, 160) + "…" : line;
                    sb.append(rel(base, f)).append(':').append(no).append(": ").append(t).append('\n');
                    hits++;
                    if (hits >= 100) break;
                }
                r.close();
            } catch (Exception ignored) {}
        }
        if (hits == 0) return "没有匹配（扫了 " + all.size() + " 个文件）";
        return hits + " 处命中" + (hits >= 100 ? "（上限 100）" : "") + "：\n" + sb;
    }

    private static String fsWrite(Kernel.Ctx ctx, String path, String content) {
        File f = resolve(ctx, path);
        int bytes = content.getBytes(StandardCharsets.UTF_8).length;
        if (!ctx.gate("fs.write", f.getAbsolutePath() + "  (" + bytes + " 字节)")) return ctx.denied("fs.write");
        ctx.onTool("fs_write", f.getAbsolutePath());
        try {
            snapshot(ctx, f, "fs_write");          // 覆盖之前先留一版旧的
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            FileOutputStream os = new FileOutputStream(f);
            os.write(content.getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();
            return "已写入 " + f.getAbsolutePath() + "（" + bytes + " 字节）";
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
    }

    private static String fsEdit(Kernel.Ctx ctx, String path, String oldText, String newText) {
        File f = resolve(ctx, path);
        if (oldText == null || oldText.isEmpty()) return "错误：old 不能为空";
        if (!f.isFile()) return "错误：不是文件：" + f.getAbsolutePath();
        if (!ctx.gate("fs.write", "edit " + f.getAbsolutePath())) return ctx.denied("fs.write");
        ctx.onTool("fs_edit", f.getAbsolutePath());
        try {
            snapshot(ctx, f, "fs_edit");           // 改之前先留一版旧的
            String content = readText(f);
            int at = content.indexOf(oldText);
            if (at < 0) return "错误：文件里找不到这段原文，未做修改。先用 fs_read 确认。";
            String updated = content.substring(0, at) + newText + content.substring(at + oldText.length());
            boolean more = updated.indexOf(oldText, at + newText.length()) >= 0;
            writeText(f, updated);
            return "已替换 1 处" + (more ? "（还有相同原文未动）" : "") + "，文件现在 " + updated.length() + " 字符。";
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
    }

    private static String clipRead(Kernel.Ctx ctx) {
        if (!ctx.gate("clip.read", "read")) return ctx.denied("clip.read");
        try {
            ClipboardManager cm = (ClipboardManager) ctx.app().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "（剪贴板为空）";
            ClipData d = cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) return "（剪贴板为空）";
            CharSequence cs = d.getItemAt(0).coerceToText(ctx.app());
            String s = cs == null ? "" : cs.toString();
            return s.isEmpty() ? "（剪贴板里没有文字）" : s;
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
    }

    private static String clipWrite(Kernel.Ctx ctx, String text) {
        if (!ctx.gate("clip.write", text.length() + " 字")) return ctx.denied("clip.write");
        try {
            ClipboardManager cm = (ClipboardManager) ctx.app().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return "错误：没有剪贴板服务";
            cm.setPrimaryClip(ClipData.newPlainText("ArsNova Agens", text));
            return "已写入剪贴板（" + text.length() + " 字）";
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        }
    }

    // ===================== 辅助（一并搬来） =====================

    private static java.util.regex.Pattern globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    i++;
                    // **/ 要能匹配"零层目录"：**/*.txt 应当匹配根目录下的 a.txt
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') {
                        sb.append("(?:.*/)?");
                        i++;
                    } else {
                        sb.append(".*");
                    }
                } else {
                    sb.append("[^/]*");
                }
            } else if (c == '?') {
                sb.append("[^/]");
            } else if (".()+|^$@%{}[]".indexOf(c) >= 0) {
                sb.append('\\').append(c);
            } else {
                sb.append(c);
            }
        }
        return java.util.regex.Pattern.compile(sb.toString());
    }

    private static void walkFiles(File dir, java.util.List<File> out, int cap) {
        if (out.size() >= cap) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (out.size() >= cap) return;
            if (f.isDirectory()) walkFiles(f, out, cap);
            else if (f.isFile()) out.add(f);
        }
    }

    private static String rel(File base, File f) {
        try {
            return base.toURI().relativize(f.toURI()).getPath();
        } catch (Exception e) {
            return f.getName();
        }
    }

    private static String readText(File f) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line; boolean first = true;
        while ((line = r.readLine()) != null) { if (!first) sb.append('\n'); sb.append(line); first = false; }
        r.close();
        return sb.toString();
    }

    private static void writeText(File f, String s) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        FileOutputStream os = new FileOutputStream(f);
        os.write(s.getBytes(StandardCharsets.UTF_8));
        os.flush();
        os.close();
    }
}
