# Security Policy / 安全披露

## Supported versions

Only the latest release on
[GitHub Releases](https://github.com/YSCTG/ArsNova-Agens/releases) (currently **101.100**) receives
security fixes. There are no long-term support branches.

只有最新发布的版本（当前 **101.100**）接收安全修复。

## Reporting a vulnerability

**请私密报告**：优先用本仓库的 **Security → Report a vulnerability**（GitHub Security Advisory）。
该私密入口在 GitHub 仓库设置里开启后可用；如果页面上没有这个按钮（尚未开启），
请不要把细节发到公开 issue —— 先开一个**只写标题、不含任何漏洞细节**的 issue（标题写 `security contact request`），
维护者会回复一个私密联系方式，再继续沟通。报告里请包含：

- 受影响的版本（`设置 → 关于` 里的版本号）与设备 / Android 版本；
- 复现步骤或 PoC（最小的即可）；
- 影响评估（能读到什么、能执行什么、是否需要用户交互 / 恶意 App / 恶意插件）。

This is a volunteer-run project without a paid security team; reports are handled on a best-effort
basis. We aim to acknowledge within a few days and to credit reporters in the release notes unless
you prefer otherwise.

## Scope

**In scope**

- The app itself (`android/src/**`, `assets/**`), the on-device helper (`android/src-vshelper/**`),
  the tool/plugin loading model, the policy gate (`Policy.java` / `Kernel.java` / `Agent.java`);
- Permission / capability bypasses: anything that lets a tool act outside the declared capability
  tier, bypass a confirmation prompt, escape a sandboxed path check, or survive a background /
  headless restriction;
- The build & release chain: `build-apk.ps1`, `tools/release.ps1`, update manifests
  (`update.json` / `SHA256SUMS`), signature and integrity checks.

**Out of scope / known trade-offs** (documented, not vulnerabilities by themselves — see
[docs/04-security.md](docs/04-security.md) §八 and §九)

- DEX plugins run in the same process with the app's own uid — installing a plugin is treated as
  executing someone else's code (`code.install`, always confirmed). Only install plugins you trust.
- The audit log is an append-only SHA-256 hash chain without an HMAC: someone who can rewrite the
  whole file can recompute the chain.
- `extras/pc-bridge/` is **not** part of the default build and has known unfixed issues
  (see its README, "已知问题（未修）"). Do not restore it without addressing those.
- Anything that requires an already-rooted device or a malicious ADB-authorized host.
- Third-party components keep their own security processes (see [NOTICE.md](NOTICE.md)).

## Safe harbour

Good-faith research on your own device / your own install is welcome. Please do not test against
other people's devices, and do not include real API keys, ADB keys or personal data in reports.

## 中文摘要

- 只支持最新发布版本；优先走 GitHub 的 **Security → Report a vulnerability** 私密报告。
  若该入口不可用，请开一个**只写标题 `security contact request`、不含细节**的公开 issue 让维护者联系你，不要直接公开漏洞细节。
- 已知取舍（DEX 插件同进程同权限、审计链无 HMAC、`extras/pc-bridge` 未修问题）见
  [docs/04-security.md](docs/04-security.md) 第八节，不属于漏洞。
- 报告里不要带真实的 API key、adbkey 或个人信息。