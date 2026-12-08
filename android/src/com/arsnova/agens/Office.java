package com.arsnova.agens;

import android.content.Context;

/**
 * 文档引擎（门面）。
 *
 * 真正的实现在 office 包里（OfficeImpl + DocxRich / PptxRich / XlsxRich）。
 * 这里只保留原来的静态入口，调用点一行都不用改。
 */
public final class Office {

    private Office() {}

    public static String write(Context c, String format, String path, String specJson) {
        return OfficeBridge.write(c, format, path, specJson);
    }
}
