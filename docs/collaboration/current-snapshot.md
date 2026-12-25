# 当前有效状态 · 2026-12-25

覆盖式更新，不追加历史；历史见 archive 与 git log。这里区分工作树清单与已执行结果。

## 构建与验证

- 最近有记录的日常 Debug 构建与签名核验、JVM 329 项及隔离设备测试源码编译于 12-24 通过。当时无设备或可用模拟器，未安装、未跑设备测试。此结果不覆盖之后的改动。
- 最近有记录的隔离全量为 12-22 Android 17 V11，14 组 252 项通过；backup-db 使用前台测试宿主，不能推断后台结果。

## 当前测试清单（静态口径）

- `app/src/test/`：65 个 Kotlin 文件含 `@Test`，共 353 处标注；不等于本轮执行数。
- `app/src/androidTest/`：48 个文件、333 处标注。分组以 [设备清单](../../scripts/verification-device-groups.ps1) 为准，14 组，预期 333 项。
- agent 88、amount-render 10、ledger-form 8、main-layout 35、record-layout 12、record-sheets 5、screen-state 11。
- asset-groups 21、category-db 20、record-db 32、session-recurring-db 31、ledger-db 10、backup-db 32、preferences 18。

## 未验证与待办

- 12-25 的[识图金额解析、清晰展示图与跨视图图片生命周期](../task/ai-image.md)、[本机分类建议、待补充卡片重构与行交互](../task/ai-confirmation.md)以及会话入口/空会话复用/去自动欢迎占位/按最后真实消息时间排序、引导词/上下文压缩设置、助手内本机上下文设置确认流程、模型窗口可选元数据解析已有源码改动，尚无对应构建、JVM 或设备结果。旧 APK 不代表当前工作树。
- 真实 API、系统选图、展示图清晰度/裁切/全屏查看、缩略图渲染与清理、窄屏深浅色与大字体、输入法、无障碍和当前设备清单待授权验证。语言切换轻微闪屏待复核。
- 历史依据：[原快照](../archive/current-snapshot-history-2026-12.md)、[设备验证记录](../archive/2026-12-21-build-test-verification.md)。
