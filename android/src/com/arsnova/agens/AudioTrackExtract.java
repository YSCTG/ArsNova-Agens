package com.arsnova.agens;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import org.json.JSONObject;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 音轨提取 —— 用系统的 MediaExtractor + MediaMuxer，**不需要 ffmpeg**。
 *
 * 桌面版用 `ffmpeg -i in.mp4 -vn out.m4a` 一条命令完成；手机上其实也能做，
 * 只是要走系统 API：把音轨的采样原样拷到新容器里（不重编码，几秒就好）。
 *
 * 能做什么：
 *  - 把视频里的音轨抽成 .m4a（手机播放器、剪辑软件都能用）
 *  - 报出采样率/声道/时长，让模型知道"有没有声音、多长"
 *
 * 做不到（如实说）：**识别语音内容**。手机上没装语音转写模型，
 * DeepSeek 的对话接口也不收音频，所以"听"这件事只能靠用户自己听，
 * 或者把音轨发给有转写能力的服务。
 */
public final class AudioTrackExtract {

    private AudioTrackExtract() {}

    public static final class Info {
        public String mimeType = "";
        public int channels;
        public int sampleRate;
        public long durationMs;
        public int bitrate;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("mime", mimeType);
                o.put("channels", channels);
                o.put("sampleRate", sampleRate);
                o.put("durationMs", durationMs);
                o.put("bitrate", bitrate);
            } catch (Exception ignored) {}
            return o;
        }
    }

    /** 读音轨元信息；没有音轨返回 null。 */
    public static Info info(File src) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(src.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                Info info = new Info();
                info.mimeType = mime;
                info.channels = f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                        ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 0;
                info.sampleRate = f.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                        ? f.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
                info.bitrate = f.containsKey(MediaFormat.KEY_BIT_RATE)
                        ? f.getInteger(MediaFormat.KEY_BIT_RATE) : 0;
                if (f.containsKey(MediaFormat.KEY_DURATION)) {
                    info.durationMs = f.getLong(MediaFormat.KEY_DURATION) / 1000;
                }
                return info;
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 把音轨原样拷到 out（容器用 mp4，扩展名 .m4a）。
     * 不重编码，所以很快、也不会掉音质。
     */
    public static boolean extract(File src, File out) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(src.getAbsolutePath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) return false;      // 没有音轨

            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            //noinspection ResultOfMethodCallIgnored
            out.delete();

            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int dst = mux.addTrack(fmt);
            mux.start();

            ex.selectTrack(track);
            ByteBuffer buf = ByteBuffer.allocate(256 * 1024);
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            long total = 0;
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                bi.offset = 0;
                bi.size = size;
                bi.presentationTimeUs = ex.getSampleTime();
                bi.flags = ex.getSampleFlags() == MediaExtractor.SAMPLE_FLAG_SYNC
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                mux.writeSampleData(dst, buf, bi);
                total += size;
                ex.advance();
                if (total > 200L * 1024 * 1024) break;    // 上限 200MB
            }
            return total > 0;
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
            if (mux != null) {
                try { mux.stop(); } catch (Throwable ignored) {}
                try { mux.release(); } catch (Throwable ignored) {}
            }
        }
    }
}
