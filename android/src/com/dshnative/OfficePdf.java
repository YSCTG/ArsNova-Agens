package com.dshnative;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 文档转 PDF —— 不需要 LibreOffice，也不需要 ffmpeg。
 *
 * 做法：先让已有的渲染器（{@link Preview}）把文档画成位图，
 * 再把位图按 A4 比例切页写进 {@link PdfDocument}。
 * 桌面版是 LibreOffice 转的（矢量、可选中文字），这里得到的是**图片式 PDF**——
 * 打印、发给人看都没问题，但不能选字、搜不到。
 *
 * 为什么不用 WebView + PrintDocumentAdapter：那条路要等异步回调、还要处理取消信号，
 * 在后台线程里容易卡；而渲染器已经能出图，直接拼 PDF 更稳。
 */
public final class OfficePdf {

    private OfficePdf() {}

    /** A4 在 150 DPI 下的像素尺寸。 */
    private static final int PAGE_W = 1240;
    private static final int PAGE_H = 1754;

    /**
     * 把 docx / xlsx 转成 PDF。
     *
     * @return null 表示成功；否则是错误说明
     */
    public static String convert(File src, File out) {
        String name = src.getName().toLowerCase();
        File png = new File(out.getParentFile(), out.getName() + ".page.png");
        String err;
        if (name.endsWith(".docx")) {
            err = Preview.renderDocx(src, png);
        } else if (name.endsWith(".xlsx")) {
            err = Preview.renderXlsx(src, png);
        } else {
            return "只支持 docx / xlsx（这个文件是 " + src.getName() + "）";
        }
        if (err != null && !err.startsWith("已")) {
            //noinspection ResultOfMethodCallIgnored
            png.delete();
            return "渲染失败：" + err;
        }
        try {
            Bitmap page = BitmapFactory.decodeFile(png.getAbsolutePath());
            if (page == null) return "渲染出来的图读不回来";
            writePdf(page, out);
            page.recycle();
            return null;
        } catch (Exception e) {
            return "写 PDF 失败：" + e.getMessage();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            png.delete();
        }
    }

    /** 把一张长图按页切好写进 PDF。 */
    private static void writePdf(Bitmap content, File out) throws Exception {
        PdfDocument doc = new PdfDocument();
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        int height = content.getHeight();
        int scaledW = PAGE_W;
        int scaledH = Math.max(1, (int) ((long) height * PAGE_W / content.getWidth()));
        int pages = Math.max(1, (int) Math.ceil((double) scaledH / PAGE_H));

        for (int i = 0; i < pages; i++) {
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create();
            PdfDocument.Page p = doc.startPage(info);
            // 这一页对应的源图区间（源图坐标）
            int srcTop = (int) ((long) i * PAGE_H * content.getWidth() / PAGE_W);
            int srcBottom = (int) Math.min(height,
                    (long) (i + 1) * PAGE_H * content.getWidth() / PAGE_W);
            if (srcBottom <= srcTop) srcBottom = Math.min(height, srcTop + 1);
            Bitmap slice = Bitmap.createBitmap(content, 0, srcTop,
                    content.getWidth(), srcBottom - srcTop);
            int drawH = Math.max(1, (int) ((long) slice.getHeight() * PAGE_W / content.getWidth()));
            p.getCanvas().drawColor(Color.WHITE);
            p.getCanvas().drawBitmap(slice, null,
                    new android.graphics.Rect(0, 0, scaledW, Math.min(drawH, PAGE_H)), paint);
            slice.recycle();
            doc.finishPage(p);
        }

        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        FileOutputStream os = new FileOutputStream(out);
        doc.writeTo(os);
        os.close();
        doc.close();
    }
}
