import com.arsnova.agens.Policy;

public class PolicyVsTest {
    static int fail = 0, pass = 0;
    static void eq(String name, Object got, Object want) {
        if (String.valueOf(got).equals(String.valueOf(want))) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + " got=" + got + " want=" + want); }
    }
    public static void main(String[] a) {
        eq("vdisplay.session registered", Policy.cap("vdisplay.session") != null, true);
        eq("vdisplay.read registered", Policy.cap("vdisplay.read") != null, true);
        eq("vdisplay.capture registered", Policy.cap("vdisplay.capture") != null, true);
        eq("vdisplay.act registered", Policy.cap("vdisplay.act") != null, true);
        // session: 主档 VD → 没有 vdOk 就 DENY；有 vdOk 变 CONFIRM
        eq("session no backend → DENY", Policy.decide("vdisplay.session", false, true, false, false), Policy.Decision.DENY);
        eq("session w/ a11y only → DENY", Policy.decide("vdisplay.session", false, true, false, false), Policy.Decision.DENY);
        eq("session w/ vd → CONFIRM", Policy.decide("vdisplay.session", false, false, false, true), Policy.Decision.CONFIRM);
        // read/capture/act: 主档 A11Y，备选 VD
        // 2026-12-20：vdisplay.* 全部挂 VD 档 —— 只有无障碍没有虚拟屏后端时不该出现必败工具
        eq("read a11y only → DENY", Policy.decide("vdisplay.read", false, true, false, false), Policy.Decision.DENY);
        eq("read vd → AUTO", Policy.decide("vdisplay.read", false, false, false, true), Policy.Decision.AUTO);
        eq("read nothing → DENY", Policy.decide("vdisplay.read", false, false, false, false), Policy.Decision.DENY);
        eq("act a11y only → DENY", Policy.decide("vdisplay.act", false, true, false, false), Policy.Decision.DENY);
        eq("act vd → AUTO", Policy.decide("vdisplay.act", false, false, false, true), Policy.Decision.AUTO);
        eq("capture vd → AUTO", Policy.decide("vdisplay.capture", false, false, false, true), Policy.Decision.AUTO);
        eq("capture a11y only → DENY", Policy.decide("vdisplay.capture", false, true, false, false), Policy.Decision.DENY);
        // 旧行为不变
        eq("fs.read always AUTO", Policy.decide("fs.read", false, false, false, false), Policy.Decision.AUTO);
        eq("code.install CONFIRM", Policy.decide("code.install", false, false, false, false), Policy.Decision.CONFIRM);
        eq("unknown cap DENY", Policy.decide("nope", true, true, true, true), Policy.Decision.DENY);
        eq("4-arg decide(vdisplay.session) DENY", Policy.decide("vdisplay.session", true, true, true), Policy.Decision.DENY);
        // ---- 2026-12-20 安全收口：adb.shell / neverAuto / 授权边界 ----
        eq("adb.shell registered", Policy.cap("adb.shell") != null, true);
        eq("adb.shell CONFIRM", Policy.decide("adb.shell", false, false, false, false), Policy.Decision.CONFIRM);
        eq("shell still AUTO", Policy.decide("shell", false, false, false, false), Policy.Decision.AUTO);
        eq("neverAuto adb.shell", Policy.neverAuto("adb.shell"), true);
        eq("neverAuto vdisplay.session", Policy.neverAuto("vdisplay.session"), true);
        eq("neverAuto vdisplay.act", Policy.neverAuto("vdisplay.act"), true);
        eq("neverAuto code.exec", Policy.neverAuto("code.exec"), true);
        eq("neverAuto vdisplay.read=false", Policy.neverAuto("vdisplay.read"), false);
        eq("neverAuto shell=false", Policy.neverAuto("shell"), false);
        eq("neverAuto fs.write=false", Policy.neverAuto("fs.write"), false);
        eq("neverAuto null=false", Policy.neverAuto(null), false);
        // scopeOf
        eq("scopeOf vdisplay slot", Policy.scopeOf("vdisplay.session", "work1"), "work1");
        eq("scopeOf vdisplay toolname", Policy.scopeOf("vdisplay.session", "vdisplay_open"), "");
        eq("scopeOf vdisplay weird", Policy.scopeOf("vdisplay.act", "a b"), "");
        eq("scopeOf fs dir", Policy.scopeOf("fs.write", "/sdcard/Download/a.txt"), "/sdcard/Download");
        eq("scopeOf net host", Policy.scopeOf("net.fetch", "GET https://example.com/x?q=1"), "example.com");
        // 授权边界（以前裸 startsWith 可绕过）
        eq("fs same dir", Policy.scopeCovers("fs.write", "/a/b", "/a/b"), true);
        eq("fs subdir", Policy.scopeCovers("fs.write", "/a/b/c", "/a/b"), true);
        eq("fs prefix trap blocked", Policy.scopeCovers("fs.write", "/a/bc", "/a/b"), false);
        eq("net same host", Policy.scopeCovers("net.fetch", "example.com", "example.com"), true);
        eq("net subdomain", Policy.scopeCovers("net.fetch", "api.example.com", "example.com"), true);
        eq("net suffix trap blocked", Policy.scopeCovers("net.fetch", "example.com.evil.tld", "example.com"), false);
        eq("net case-insensitive", Policy.scopeCovers("net.fetch", "Example.COM", "example.com"), true);
        eq("vd exact slot", Policy.scopeCovers("vdisplay.session", "work1", "work1"), true);
        eq("vd other slot", Policy.scopeCovers("vdisplay.session", "work2", "work1"), false);
        eq("vd empty grant rejected", Policy.scopeCovers("vdisplay.session", "work1", ""), false);
        eq("vd toolname scope rejected", Policy.scopeCovers("vdisplay.session", "", "work1"), false);
        eq("cap-level empty grant ok", Policy.scopeCovers("shell", "", ""), true);
        eq("scoped grant no longer wildcards", Policy.scopeCovers("shell", "", "/some/dir"), false);
        eq("summary has adb.shell", Policy.summary(false, false, false, false).contains("adb.shell"), true);
        eq("summary has adb.shell w/o vd", Policy.summary(false, true, false, false).contains("adb.shell"), true);
        eq("summary no vdisplay w/o backend", Policy.summary(false, true, false, false).contains("vdisplay.session"), false);
        System.out.println(pass + " pass, " + fail + " fail");
        System.exit(fail == 0 ? 0 : 1);
    }
}
