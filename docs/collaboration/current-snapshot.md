# 当前有效状态 · 2026-12-26

覆盖式更新，不追加历史；历史见 archive 与 git log。这里区分工作树清单与已执行结果。

## 构建与验证

- 最近有记录的日常 Debug 构建与签名核验、JVM 329 项及隔离设备测试源码编译于 12-24 通过。当时无设备或可用模拟器，未安装、未跑设备测试。此结果不覆盖之后的改动。
- 最近有记录的隔离全量为 12-22 Android 17 V11，14 组 252 项通过；backup-db 使用前台测试宿主，不能推断后台结果。

## 当前测试清单（静态口径）

- `app/src/test/`：71 个 Kotlin 文件含 `@Test`，共 378 处标注；不等于本轮执行数。
- `app/src/androidTest/`：57 个文件、392 处标注。分组以 [设备清单](../../scripts/verification-device-groups.ps1) 为准，14 组，预期 392 项。
- agent 103、amount-render 10、ledger-form 13、main-layout 39、record-layout 12、record-sheets 5、screen-state 11。
- asset-groups 30、category-db 23、record-db 35、session-recurring-db 42、ledger-db 10、backup-db 37、preferences 22。

## 未验证与待办

- 2026-12-25 全局资产/双向同步关联、v51 数据库迁移（所有正常资产默认全部现有及未来账本可用，清空旧双向可用策略/白名单与 pair override；支持 v47 及以下旧库和已 v50 安装，迁移后手动限制保留，归档资产不自动恢复且恢复后按默认可用）、v50 归档时间、ZIP v8/JSON v4 备份映射（旧 ZIP v2-v7 与 JSON v1-v3 导入忽略旧隔离策略，新格式往返显式策略）、手动余额摘要与按账本资产流水筛选已有源码改动。正常及归档资产全局管理，归档详情只读；恢复/永久删除保留保护与最终事务复验，旧 `ledgerId` 仅兼容。关联范围预览/确认包含新增、移除、显式例外、未来范围与陈旧状态拒写，资产“适用账本”编辑入口已移入编辑资产页且详情仅静态展示，首页与详情菜单不再提供独立入口；迁移及旧备份回归测试源码已补充。新增 `RecurringAccountAvailabilityTest` 与 `AiRecordLocalDirectoryBoundaryTest` 已登记。上述源码与测试源码改动均未构建、未运行测试或设备验证。
- 12-25 的[识图金额解析、清晰展示图与跨视图图片生命周期](../task/ai-image.md)、[本机分类建议、待补充卡片重构与行交互](../task/ai-confirmation.md)、只读查询结果默认折叠与同轮连续查询合并入口，以及会话入口/空会话复用/去自动欢迎占位/按最后真实消息时间排序、引导词/上下文压缩设置、助手内本机上下文设置确认流程、模型窗口可选元数据解析、会话自动归档与手动重命名/归档/取消归档/删除已有源码改动，尚无对应构建、JVM 或设备结果。旧 APK 不代表当前工作树。
- 真实 API、系统选图、展示图清晰度/裁切/全屏查看、缩略图渲染与清理、窄屏深浅色与大字体、输入法、无障碍和当前设备清单待授权验证；新增弹窗、资产面板与账本管理 Android 仪器测试源码已登记、未运行（含更新后的 `LedgerSetupFormTest` 与新增 `LedgerManagementFragmentTest`）。账本列表/账户范围保存/合并删除路径未验证。语言切换轻微闪屏待复核。
- 历史依据：[原快照](../archive/current-snapshot-history-2026-12.md)、[设备验证记录](../archive/2026-12-21-build-test-verification.md)。
