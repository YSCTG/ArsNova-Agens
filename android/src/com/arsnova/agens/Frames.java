package com.arsnova.agens;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 视频取帧 —— 用 Android 自带的 {@link MediaMetadataRetriever}，**不需要 ffmpeg**。
 *
 * 为什么需要它：模型之前想"看看这个视频讲了什么"，找不到取帧工具，
 * 就去 shell 里找 ffmpeg，发现没装，于是只能靠标题/评论硬猜。
 * 其实系统 API 就能取帧，几十行代码的事。
 *
 * 边界（如实写在工具说明里）：
 *  - 能取**画面**，不能解码音频、不能理解画面内容（那是模型的事）
 *  - 只支持系统能解的容器（mp4/mkv/webm/3gp…）；读不了的会明确报错
 */
public final class Frames {

    private Frames() {}

    public static final class Info {
        public final int width;
        public final int height;
        public final long durationMs;

        Info(int width, int height, long durationMs) {
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
        }
    }

    private static MediaMetadataRetriever open(File src) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(src.getAbsolutePath());
        return r;
    }

    /** 读基本元信息（宽高、时长）。失败抛异常，由调用方转成可读错误。 */
    public static Info info(File src) throws Exception {
        MediaMetadataRetriever r = open(src);
        try {
            int w = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            long d = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            return new Info(w, h, d);
        } finally {
            try { r.release(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 取某一时刻的画面，存成 PNG 返回文件。
     *
     * @param atMs 目标时间（毫秒）；超出时长会被夹到末尾
     */
    public static File frameAt(File src, long atMs, File out) throws Exception {
        MediaMetadataRetriever r = open(src);
        try {
            long d = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            long t = atMs;
            if (d > 0 && t > d) t = Math.max(0, d - 200);
            if (t < 0) t = 0;
            // CLOSEST_SYNC 比 CLOSEST 快很多，抽帧够用；找不到再退一步
            Bitmap bm = r.getFrameAtTime(t * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (bm == null) bm = r.getFrameAtTime(t * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
            if (bm == null) throw new Exception("这一帧取不到（可能是纯音频区间或解码器不支持）");

            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            FileOutputStream os = new FileOutputStream(out);
            bm.compress(Bitmap.CompressFormat.PNG, 90, os);
            os.close();
            bm.recycle();
            return out;
        } finally {
            try { r.release(); } catch (Throwable ignored) {}
        }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return 0; }
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s.trim()); } catch (Throwable t) { return 0; }
    }

    // ---------------- 整段扫描：挑出"画面变化明显"的帧 ----------------

    private static final class Cand {
        final long at;
        final Bitmap bm;
        Cand(long at, Bitmap bm) { this.at = at; this.bm = bm; }
    }

    /**
     * 均匀采样一批候选帧，再按"和上一帧的差异"挑出变化的那些。
     *
     * 为什么这么做：等间隔抽 8 帧经常抽到同一段静止画面，模型看不出节奏；
     * 先粗采样、再按像素差挑，等于用系统 API 做了个廉价的镜头切换检测。
     *
     * @param maxFrames 最多返回几帧（1–8）
     */
    public static java.util.List<File> scan(File src, int maxFrames, File dir, String prefix,
                                            java.util.List<Long> outTimes) throws Exception {
        int want = Math.max(1, Math.min(8, maxFrames));
        MediaMetadataRetriever r = open(src);
        java.util.List<File> out = new java.util.ArrayList<>();
        try {
            long dur = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if (dur <= 0) throw new Exception("读不出时长（系统解不了这个容器？）");

            int samples = Math.min(24, Math.max(want * 3, 8));
            java.util.List<Cand> cands = new java.util.ArrayList<>();
            for (int i = 0; i < samples; i++) {
                long at = (long) (dur * (i + 0.5) / samples);
                Bitmap bm = r.getFrameAtTime(at * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (bm == null) continue;
                cands.add(new Cand(at, small(bm)));
                bm.recycle();
            }
            if (cands.isEmpty()) throw new Exception("一帧都没解出来");

            // 计算相邻差异，按差异从大到小挑
            final java.util.Map<Integer, Integer> score = new java.util.HashMap<>();
            score.put(0, Integer.MAX_VALUE);          // 首帧一定保留
            for (int i = 1; i < cands.size(); i++) {
                score.put(i, diff(cands.get(i - 1).bm, cands.get(i).bm));
            }
            java.util.List<Integer> order = new java.util.ArrayList<>(score.keySet());
            java.util.Collections.sort(order, new java.util.Comparator<Integer>() {
                @Override public int compare(Integer a, Integer b) {
                    return score.get(b) - score.get(a);
                }
            });
            java.util.List<Integer> picked = new java.util.ArrayList<>();
            for (Integer i : order) {
                if (picked.size() >= want) break;
                picked.add(i);
            }
            java.util.Collections.sort(picked);

            for (Integer i : picked) {
                Cand cd = cands.get(i);
                File outFile = new File(dir, prefix + "-" + (cd.at / 1000) + "s.png");
                Bitmap full = r.getFrameAtTime(cd.at * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (full == null) continue;
                File parent = outFile.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                FileOutputStream os = new FileOutputStream(outFile);
                full.compress(Bitmap.CompressFormat.PNG, 88, os);
                os.close();
                full.recycle();
                out.add(outFile);
                if (outTimes != null) outTimes.add(cd.at);
            }
            for (Cand cd : cands) cd.bm.recycle();
            return out;
        } finally {
            try { r.release(); } catch (Throwable ignored) {}
        }
    }

    /** 缩到 16x16 用来算差异：够灵敏，又便宜。 */
    private static Bitmap small(Bitmap bm) {
        return Bitmap.createScaledBitmap(bm, 16, 16, true);
    }

    /** 两张缩小图的平均通道差。 */
    private static int diff(Bitmap a, Bitmap b) {
        long sum = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int pa = a.getPixel(x, y), pb = b.getPixel(x, y);
                sum += Math.abs(((pa >> 16) & 0xFF) - ((pb >> 16) & 0xFF));
                sum += Math.abs(((pa >> 8) & 0xFF) - ((pb >> 8) & 0xFF));
                sum += Math.abs((pa & 0xFF) - (pb & 0xFF));
            }
        }
        return (int) (sum / (16 * 16 * 3));
    }
}
