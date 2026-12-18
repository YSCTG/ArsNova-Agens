# extras/pc-bridge · 电脑协同（已移出默认发行版）

> **2026-12-18 起，手机 ↔ 电脑协同（`relay` 能力包 + 电脑端 `pc-bridge/`）不再打进 APK。**
> 主线收窄为「手机本机的原生 Agent 运行时」——只有手机的用户用不到它，而它在总检查里占了
> 1 个 Critical + 3 个 High + 一批中低危发现。

## 这里有什么

| 路径 | 是什么 |
|---|---|
| `pc-bridge/`（本目录下的 `arsnova-node.mjs` 等） | 电脑端：单文件 Node 程序（面板 / 中继 / Agent 表 / 任务队列 / 白名单命令） |
| `selftest.mjs` | 电脑端自检（不需要手机）：`node selftest.mjs`，9 项 |
| `test-client.mjs` / `selftest-client.mjs` | 假手机 / 自检用的中继客户端 |
| `android/PkgRelay.java` | 手机侧能力包（`relay` 包，7 个 `pc_*` 工具 + 设置节） |
| `docs/05-pc-bridge.md` | 协议文档（配对、加密、消息格式、任务队列、安全边界） |

最后一个**在树内**的版本：commit `7d6c10f`（含 C2 闸门收口、H14–H16 的 pc-bridge 修复）。

## 从默认构建里删掉了什么

- `Pkgs.java` 的 `dexPkgs` 表：去掉 `{"relay", "PkgRelay"}`
- `build-apk.ps1` 的 `$optPkgs`：去掉 `@{ Name = "PkgRelay"; Dex = "relay" }`
- `AndroidManifest.xml`：删掉 `MainActivity` 上的 `arsnova://pair` VIEW/BROWSABLE intent-filter
- `MainActivity.java`：删掉 `handlePairLink()` 及 `onCreate`/`onNewIntent` 两处调用

## 已知问题（保留在此，未修）

- **C3**：配对码路径把整条配对串（含 32 字节 AES 密钥）**明文**发到公共 ntfy 的
  `arsnova-pair-<8位码>` 主题；读到即拿密钥、无轮换无吊销。`--print` 手工粘贴整串是唯一不经中继的方式。
- **H11**（随深链一起删除）：原来的 `arsnova://pair` 深链无确认即可重配对。
- 电脑端白名单**不是对抗恶意代码的安全边界**（`node` / `python` 本身能执行任意代码）；
  它只防手滑与单条破坏性命令。命令现在拆 argv 后 `shell:false` 直执，`&& | ; > < $()` 被拒绝。
- 中继（默认 ntfy.sh）是第三方依赖；没有重放保护。

## 想把它装回去

1. 把 `android/PkgRelay.java` 拷回 `android/src/com/arsnova/agens/`
2. `Pkgs.java` 的 `dexPkgs` 加 `{"relay", "PkgRelay"}`；`build-apk.ps1` 的 `$optPkgs` 加
   `@{ Name = "PkgRelay"; Dex = "relay" }`
3. 从 `git show 7d6c10f:android/src/com/arsnova/agens/MainActivity.java` 取回 `handlePairLink`
   与两处调用，`AndroidManifest.xml` 恢复 `<intent-filter>`（`arsnova://pair`）
4. `.\build-apk.ps1` → 装真机 → `cd extras/pc-bridge && node selftest.mjs`
5. 或者更干净：把它做成独立仓库 / 单独的插件包，不复用宿主里的深链入口