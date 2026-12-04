package org.libreoffice.android;

/**
 * LibreOffice 引擎的引导层。
 *
 * 为什么由我们自己写：这个类在 Viewer 的 dex 里没有（它走的是另一条 init 路径），
 * 但 `liblo-native-code.so` 里**导出的是按类名绑定的 JNI 符号**：
 *
 *   Java_org_libreoffice_android_Bootstrap_setup__Ljava_lang_String_2...
 *
 * 只要我们的应用里存在同名类、同名同签名的方法，这些符号就会绑上来。
 * 签名照着 `sal/android/lo-bootstrap.c` 里的注释核对过。
 *
 * 它的职责只有一件事：把 dataDir / cacheDir / APK 路径交给 C++ 侧，
 * 后面的资源解包、SAL 环境变量、用户配置目录都由引擎自己处理。
 */
public final class Bootstrap {

    private Bootstrap() {}

    /** @return 是否成功（C++ 侧会 mmap 这个 APK 来读 assets）。 */
    public static native boolean setup(String dataDir, String cacheDir, String apkFile);

    public static native int getpid();

    public static native void system(String cmdline);

    public static native void putenv(String string);

    public static native void setCommandArgs(Object argv);

    public static native void redirectStdio(boolean state);

    public static native long address_of_direct_byte_buffer(java.nio.ByteBuffer buffer);
}
