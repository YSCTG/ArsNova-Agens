package com.dshnative;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 成果物面板：把"做出来的东西"集中在一个地方。
 *
 * 以前它们散在聊天的文件卡里——翻历史才能找到三天前生成的报告。
 * 这里按**产出类型**归类（文档 / 网页 / 媒体 / APK），按修改时间倒序，
 * 点一下直接用系统应用打开。
 *
 * 判断"是不是成果物"只用扩展名，不看内容：这是一份**便利清单**，不是真相来源。
 */
public class ArtifactsActivity extends Activity {

    /** 归类的顺序就是界面上的顺序。 */
    private static final String[][] KINDS = {
            {"文档", ".docx", ".xlsx", ".pptx", ".pdf", ".md", ".txt"},
            {"网页", ".html", ".htm", ".css", ".js", ".json"},
            {"媒体", ".png", ".jpg", ".jpeg", ".webp", ".mp4", ".m4a", ".wav", ".mp3"},
            {"应用", ".apk", ".zip"},
    };

    private static final int MAX_SCAN = 4000;   // 文件太多时只扫这么多，防卡死

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(getColor(R.color.bg_base));
        getWindow().setNavigationBarColor(getColor(R.color.bg_base));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg_base));

        // 标题栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(16), dp(16), dp(8));
        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        back.setTextColor(getColor(R.color.label_primary));
        back.setPadding(0, 0, dp(14), 0);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("成果物");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(getColor(R.color.label_primary));
        bar.addView(title);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), 0, dp(16), dp(24));
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        build(list);
    }

    private void build(LinearLayout list) {
        File ws;
        try {
            ws = Ws.active(this);
        } catch (Throwable t) {
            list.addView(hint("工作区不可用：" + t.getMessage()));
            return;
        }

        List<File> all = new ArrayList<>();
        collect(ws, all, 0);
        if (all.isEmpty()) {
            list.addView(hint("工作区里还没有产出文件。\n让 agent 生成文档、网页或 APK，它们会出现在这里。"));
            return;
        }
        all.sort(new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });

        int shown = 0;
        for (String[] kind : KINDS) {
            List<File> hit = new ArrayList<>();
            for (File f : all) {
                String n = f.getName().toLowerCase();
                for (int i = 1; i < kind.length; i++) {
                    if (n.endsWith(kind[i])) { hit.add(f); break; }
                }
            }
            if (hit.isEmpty()) continue;
            list.addView(section(kind[0] + " · " + hit.size()));
            int cap = Math.min(hit.size(), 40);
            for (int i = 0; i < cap; i++) list.addView(row(hit.get(i), ws));
            shown += cap;
            if (hit.size() > cap) list.addView(hint("（还有 " + (hit.size() - cap) + " 个没列出）"));
        }
        if (shown == 0) {
            list.addView(hint("扫描了 " + all.size() + " 个文件，没有可识别的产出类型。"));
        }
    }

    /** 递归收集文件（跳过明显的中间产物）。 */
    private void collect(File dir, List<File> out, int depth) {
        if (depth > 4 || out.size() >= MAX_SCAN) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (out.size() >= MAX_SCAN) return;
            if (f.isDirectory()) {
                String n = f.getName();
                if (n.equals("node_modules") || n.equals(".git") || n.equals("frames")) continue;
                collect(f, out, depth + 1);
            } else {
                out.add(f);
            }
        }
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(getColor(R.color.label_tertiary));
        t.setPadding(0, dp(16), 0, dp(6));
        return t;
    }

    private TextView hint(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(getColor(R.color.label_secondary));
        t.setPadding(0, dp(12), 0, dp(12));
        return t;
    }

    private View row(final File f, final File ws) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        TextView nm = new TextView(this);
        nm.setText(f.getName());
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nm.setTextColor(getColor(R.color.label_primary));
        card.addView(nm);

        TextView meta = new TextView(this);
        String rel = f.getAbsolutePath().replace(ws.getAbsolutePath(), "");
        meta.setText(sizeOf(f) + " · " + ago(f.lastModified()) + " · " + rel);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        meta.setTextColor(getColor(R.color.label_tertiary));
        meta.setPadding(0, dp(3), 0, 0);
        card.addView(meta);

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { open(f); }
        });
        return card;
    }

    private void open(File f) {
        try {
            Uri uri = FileProviderX.uriFor(this, f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mimeOf(f.getName()));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("打不开：" + t.getMessage());
        }
    }

    private static String mimeOf(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        if (n.endsWith(".md") || n.endsWith(".txt") || n.endsWith(".json") || n.endsWith(".js")) {
            return "text/plain";
        }
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        return "*/*";
    }

    private static String sizeOf(File f) {
        long b = f.length();
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", b / 1024.0 / 1024.0);
    }

    private static String ago(long ms) {
        long d = System.currentTimeMillis() - ms;
        long min = d / 60000;
        if (min < 1) return "刚刚";
        if (min < 60) return min + " 分钟前";
        long h = min / 60;
        if (h < 24) return h + " 小时前";
        return (h / 24) + " 天前";
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
