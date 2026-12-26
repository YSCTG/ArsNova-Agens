# iOS 旁支（历史 / 不维护）

> **状态（2026-12-27）：已停止维护。** 这里保留了早期 iOS 版（`DSHEngine` Swift 包 + SwiftUI `App/`）的源码与设计稿，
> 仅作历史参考。当前代码在 iOS 工具链上**编译不通过**，对应的 GitHub Actions 工作流（`.github/workflows/ios-*.yml`）
> 已改为只支持手动 `workflow_dispatch`，不再随 push 自动运行。
>
> 受支持的产品与全部开发活动都在 Android 侧：
> - 构建：[docs/06-build.md](../docs/06-build.md) · `pwsh -NoProfile -File build-apk.ps1`
> - 架构与交接：[docs/08-handoff.md](../docs/08-handoff.md) · [AGENT-HANDOFF.md](../AGENT-HANDOFF.md)
> - 设计稿（未实现）：[docs/ios-plan.md](../docs/ios-plan.md)、`docs/ios-parity.md`、`docs/ios-progress.md`、`docs/ios-capabilities.md`、`docs/ios-install.md`
>
> 早期改名前的安装包 `DSHNative-unsigned.ipa` 已从仓库移除（2026-12-26 审计 Low 项）。
