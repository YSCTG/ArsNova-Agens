package com.arsnova.agens;

import org.json.JSONObject;

import java.io.File;

/**
 * 能力包：图像与卡片。
 *
 * 已搬：image_read（把图挂给模型看）、render（渲染 HTML/网页卡片）。
 * 待搬：video_scan / video_audio / video_frame / screenshot
 *      —— 它们要碰 Media / Video 的内部状态，等 media 那层的钩子定下来再说。
 */
public final class PkgMedia {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("media", "图像与视频");
        p.version = "1.1";
        p.requires.add("fs");
        p.tools.add(new ImageRead());
        p.tools.add(new Render());
        p.tools.add(new Screenshot());
        p.tools.add(new VideoScan());
        p.tools.add(new VideoAudio());
        p.tools.add(new VideoFrame());
        Kernel.register(p);
        Kernel.declare("media", "image_read", "render", "screenshot",
                "video_scan", "video_audio", "video_frame");
    }

    /** 把一张图挂到下一轮对话里给模型看。 */
    static final class ImageRead extends Kernel.PkgTool {
        public String name() { return "image_read"; }
        public String capability() { return "fs.read"; }
        public String description() {
            return "把工作区里的图片读进对话（png/jpg/webp，8MB 以内），下一轮你会直接看到它。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"}, new String[]{"图片路径"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path";
            File img = new File(rel);
            if (!img.isAbsolute()) img = new File(ctx.workspace(), rel);
            if (!img.isFile()) return "错误：找不到图片 " + rel;

            String low = img.getName().toLowerCase();
            if (!(low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                    || low.endsWith(".webp"))) {
                return "错误：只支持 png / jpg / webp（这个是 " + img.getName() + "）";
            }
            if (img.length() > 8L * 1024 * 1024) {
                return "错误：图片 " + (img.length() / 1024 / 1024)
                        + " MB，超过 8 MB 上限（先缩小再读）";
            }
            android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(img.getAbsolutePath(), opt);
            if (opt.outWidth <= 0 || opt.outHeight <= 0) {
                return "错误：这不是一张能解码的图片（文件可能损坏）";
            }
            ctx.attachImage(img);
            ctx.noteImageLabel("这是用户让你看的图片：" + img.getName());
            ctx.onTool("image_read", img.getName());
            return "图片 " + opt.outWidth + "x" + opt.outHeight
                    + "，" + (img.length() / 1024) + " KB。下一轮你会直接看到它。";
        }
    }


    /** 截屏：走 Screen（Shizuku shell 或 MediaProjection），存应用私有缓存。 */
    static final class Screenshot extends Kernel.PkgTool {
        public String name() { return "screenshot"; }
        public String capability() { return "screen.capture"; }
        public String description() {
            return "截一张当前屏幕，下一轮你会直接看到这张图。（不弹授权框，需先在设置里开过截屏授权）";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            if (!Screen.ready()) return "还没授权截屏。设置 → 环境 → 截屏授权，点一次就好。";
            android.graphics.Bitmap bm = Screen.capture();
            if (bm == null) return "截屏失败（可能刚授权还没出帧，稍等再试）";
            // 存应用私有缓存：共享目录会被媒体库索引，截图就跑到相册里去了
            java.io.File out = Shots.newFile(ctx.app());
            Shots.cleanup(ctx.app());
            try {
                java.io.FileOutputStream os = new java.io.FileOutputStream(out);
                bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, os);
                os.close();
            } catch (Exception e) {
                bm.recycle();
                return "保存截图失败：" + e.getMessage();
            }
            ctx.onTool("screenshot", out.getName());
            int w = bm.getWidth(), h = bm.getHeight();
            bm.recycle();
            ctx.attachImage(out);
            return "已截屏 " + w + "x" + h + " 像素。下一轮你会直接看到这张图。"
                    + "（截图是临时的：你看到之后它就会被删掉，不会留在相册里）";
        }
    }

    /** 渲染 HTML / 网页卡片（不走系统浏览器）。 */
    static final class Render extends Kernel.PkgTool {
        public String name() { return "render"; }
        public String capability() { return "agent.render"; }
        public String description() {
            return "把一个 HTML 片段或网页 URL 渲染成卡片，直接展示给用户看。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"html", "url"}, new String[]{"string", "string"},
                    new String[]{"HTML 片段（≤200KB）", "网页地址（和 html 二选一）"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String html = a.optString("html", "");
            String url = a.optString("url", "");
            if (html.isEmpty() && url.isEmpty()) return "错误：html 和 url 至少给一个";
            if (html.length() > 200000) return "错误：HTML 太大（上限 200KB）";
            // 模型有时会把 < 转义成 &lt;，WebView 就会把源码当文本显示
            if (!html.contains("<") && html.contains("&lt;")) {
                html = html.replace("&lt;", "<").replace("&gt;", ">")
                           .replace("&quot;", "\"").replace("&#39;", "'")
                           .replace("&amp;", "&");
            }
            if (!ctx.gate("agent.render", html.isEmpty() ? url : "html")) return ctx.denied("agent.render");
            ctx.onRender(html.isEmpty() ? null : html, html.isEmpty() ? url : null);
            ctx.onTool("render", html.isEmpty() ? url : (html.length() + " 字符 HTML"));
            return html.isEmpty() ? "已渲染网页卡片：" + url
                    : "已渲染 HTML 卡片（" + html.length() + " 字符）";
        }
    }

    static final class VideoScan extends Kernel.PkgTool {
        public String name() { return "video_scan"; }
        public String capability() { return "fs.read"; }
        public String description() { return "扫出视频里变化明显的几帧，直接给你看。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"path", "count"}, new String[]{"string", "integer"}, new String[]{"视频路径", "取几帧，默认 6"}), new String[]{"path"}); }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            android.content.Context c = ctx.app();
                        String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path（视频文件）";
            File vf = new File(rel);
            if (!vf.isAbsolute()) vf = new File(ctx.workspace(), rel);
            if (!vf.isFile()) return "错误：找不到视频 " + rel;
            int count = Math.max(1, Math.min(8, a.optInt("count", 6)));
            try {
                File dir = new File(ctx.workspace(), "frames");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                java.util.List<Long> times = new java.util.ArrayList<>();
                java.util.List<File> made = Frames.scan(vf, count, dir,
                        "scan-" + vf.getName().replaceAll("\\W+", "_"), times);
                if (made.isEmpty()) return "错误：一帧都没取到";
                for (java.io.File f : made) ctx.attachImage(f);
                ctx.noteImageLabel("这是视频里变化明显的 " + made.size() + " 帧（按时间顺序）。");
                ctx.onTool("video_scan", made.size() + " 帧");
                StringBuilder sb = new StringBuilder();
                sb.append("扫出 ").append(made.size()).append(" 帧：\n");
                for (int i = 0; i < made.size(); i++) {
                    sb.append("· ").append(String.format("%.1f", times.get(i) / 1000.0))
                      .append(" 秒 → ").append(made.get(i).getName()).append("\n");
                }
                sb.append("下一轮你会直接看到这些图，据此判断内容与节奏。");
                return sb.toString();
            } catch (Exception e) {
                return "扫描失败：" + e.getMessage();
            }
        }
    }

    static final class VideoAudio extends Kernel.PkgTool {
        public String name() { return "video_audio"; }
        public String capability() { return "fs.write"; }   // 它会写 out 文件，不是只读
        public String description() { return "把视频音轨抽成 m4a。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"path", "out"}, new String[]{"string", "string"}, new String[]{"视频路径", "输出 m4a 路径"}), new String[]{"path"}); }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            android.content.Context c = ctx.app();
                        String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path（视频文件）";
            File vf = new File(rel);
            if (!vf.isAbsolute()) vf = new File(ctx.workspace(), rel);
            if (!vf.isFile()) return "错误：找不到视频 " + rel;
            AudioTrackExtract.Info info = AudioTrackExtract.info(vf);
            if (info == null) return "这个文件里没有音轨（只有画面）。";
            String outName = a.optString("out", "").trim();
            if (outName.isEmpty()) {
                String base = vf.getName();
                int dot = base.lastIndexOf('.');
                outName = (dot > 0 ? base.substring(0, dot) : base) + ".m4a";
            }
            File out = new File(outName);
            if (!out.isAbsolute()) out = new File(ctx.workspace(), outName);
            try {
                boolean ok = AudioTrackExtract.extract(vf, out);
                ctx.onTool("video_audio", ok ? out.getName() : "无音轨");
                if (!ok) return "没有可提取的音频采样。";
                StringBuilder sb = new StringBuilder();
                sb.append("音轨已抽出 → ").append(outName).append("\n");
                sb.append("格式：").append(info.mimeType)
                  .append(" · ").append(info.sampleRate).append(" Hz")
                  .append(" · ").append(info.channels).append(" 声道");
                if (info.bitrate > 0) sb.append(" · ").append(info.bitrate / 1000).append(" kbps");
                sb.append(" · ").append(String.format("%.1f", info.durationMs / 1000.0)).append(" 秒\n");
                sb.append("注意：我听不了音频内容（没有语音转写），只能把音轨交给你自己听。");
                return sb.toString();
            } catch (Exception e) {
                return "提取失败：" + e.getMessage();
        }
    }

    }
    static final class VideoFrame extends Kernel.PkgTool {
        public String name() { return "video_frame"; }
        public String capability() { return "fs.read"; }
        public String description() { return "在指定时间点取帧。"; }
        public JSONObject schema() throws Exception { return ToolCatalog.schema(ToolCatalog.props(new String[]{"path", "at", "count"}, new String[]{"string", "string", "integer"}, new String[]{"视频路径", "时间点，如 1.5 或 0:03", "取几帧"}), new String[]{"path"}); }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            android.content.Context c = ctx.app();
                        String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path（视频文件）";
            File vf = new File(rel);
            if (!vf.isAbsolute()) vf = new File(ctx.workspace(), rel);
            if (!vf.isFile()) return "错误：找不到视频 " + rel;
            int count = Math.max(1, Math.min(6, a.optInt("count", 1)));
            try {
                Frames.Info info = Frames.info(vf);
                long dur = info.durationMs;
                if (dur <= 0) return "错误：读不出时长（这个容器可能系统解不了）";

                File dir = new File(ctx.workspace(), "frames");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                java.util.List<String> made = new java.util.ArrayList<>();
                StringBuilder sb = new StringBuilder();
                sb.append("视频 ").append(info.width).append("x").append(info.height)
                  .append("，时长 ").append(String.format("%.1f", dur / 1000.0)).append(" 秒。\n");

                if (count == 1) {
                    long at = a.has("at") ? (long) (a.optDouble("at", dur / 2000.0) * 1000) : dur / 2;
                    File out = new File(dir, "frame-" + vf.getName().replaceAll("\\W+", "_")
                            + "-" + (at / 1000) + "s.png");
                    Frames.frameAt(vf, at, out);
                    made.add(out.getAbsolutePath());
                    sb.append("取了第 ").append(String.format("%.1f", at / 1000.0)).append(" 秒的画面。\n");
                } else {
                    for (int i = 0; i < count; i++) {
                        long at = (long) (dur * (i + 0.5) / count);
                        File out = new File(dir, "frame-" + vf.getName().replaceAll("\\W+", "_")
                                + "-" + (at / 1000) + "s.png");
                        Frames.frameAt(vf, at, out);
                        made.add(out.getAbsolutePath());
                        sb.append("· 第 ").append(String.format("%.1f", at / 1000.0)).append(" 秒 → ")
                          .append(out.getName()).append("\n");
                    }
                }
                if (made.isEmpty()) return "错误：一帧都没取到";
                for (String p : made) ctx.attachImage(new File(p));
                ctx.noteImageLabel("这是视频里的画面（共 " + made.size() + " 帧）。");
                ctx.onTool("video_frame", made.size() + " 帧");
                sb.append("画面已存入 frames/，**下一轮你会直接看到这 ").append(made.size())
                  .append(" 张图**，据此描述内容。");
                return sb.toString();
            } catch (Exception e) {
                return "取帧失败：" + e.getMessage()
                        + "（系统解码器不支持这个容器时，可以先转成 mp4 或用 ffmpeg——注意手机版没装）";
            }
        }
    }
}
