package com.dshnative;

/**
 * 能力包的装配点。
 *
 * 一个包一个类（PkgOffice、PkgFs、PkgShell…），这里只负责按顺序装进来。
 * 这样"有哪些能力"是一眼可见的清单，而不再是散落在 2980 行 Agent 里的 87 个 if。
 */
final class Pkgs {

    private Pkgs() {}

    private static boolean installed;

    static synchronized void installAll() {
        if (installed) return;
        PkgOffice.install();
        installed = true;
    }
}
