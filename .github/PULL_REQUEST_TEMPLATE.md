## 改了什么

<!-- 一两句话说清：解决了什么问题；关联 issue 的话写 Fixes #xxx -->

## 怎么验证的

- [ ] `pwsh -NoProfile -File build-apk.ps1` 构建通过（含可见性守卫）
- [ ] `pwsh -NoProfile -File tools\test\run-tests.ps1` 通过（改了 Policy / 授权相关时必跑）
- [ ] 真机 / 模拟器实际跑过（写明设备与 Android 版本）；没条件跑就写"未真机验证"
- [ ] 改了版本位时：`AndroidManifest.xml` / `AbTools.java` 同步（`update.json` 只由 `tools/release.ps1` 改）

## 检查清单

- [ ] 新能力是独立 dex 包 / 插件（「一切皆插件」）；宿主只加了原语
- [ ] 新增能力已进 `Policy` 表（能力名写错会让工具静默消失）
- [ ] 跨 dex 调用的宿主成员是 `public`（不同 DexClassLoader 下包私有会 IllegalAccessException）
- [ ] 没有提交密钥 / 个人信息 / `build/` 产物