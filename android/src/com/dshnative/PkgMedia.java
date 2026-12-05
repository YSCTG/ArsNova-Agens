package com.dshnative;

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
        Kernel.register(p);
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
}
