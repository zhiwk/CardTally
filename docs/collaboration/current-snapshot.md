# 当前有效状态 · 2026-12-26

覆盖式更新，不追加历史；历史见 archive 与 git log。这里区分工作树清单与已执行结果。

## 构建与验证

- 最近有记录的日常 Debug 构建与签名核验、JVM 329 项及隔离设备测试源码编译于 12-24 通过。当时无设备或可用模拟器，未安装、未跑设备测试。此结果不覆盖之后的改动。
- 最近有记录的隔离全量为 12-22 Android 17 V11，14 组 252 项通过；backup-db 使用前台测试宿主，不能推断后台结果。

## 当前测试清单（静态口径）

- `app/src/test/`：72 个 Kotlin 文件含 `@Test`，共 395 处标注；不等于本轮执行数。
- `app/src/androidTest/`：57 个文件、395 处标注。分组以 [设备清单](../../scripts/verification-device-groups.ps1) 为准，14 组，预期 395 项。
- agent 103、amount-render 10、ledger-form 13、main-layout 42、record-layout 12、record-sheets 5、screen-state 11。
- asset-groups 30、category-db 23、record-db 35、session-recurring-db 42、ledger-db 10、backup-db 37、preferences 22。

## 未验证与待办

- 2026-12-25 全局资产与 v51 数据库迁移（所有正常资产默认全部现有及未来账本可用，旧库和备份兼容）、v50 归档时间、ZIP v8/JSON v4 备份映射、手动余额摘要与资产流水按账本筛选已有改动。2026-12-26 用户先确认资产侧无适用账本入口/展示，账本新建编辑是唯一关联入口；最新又确认归档资产从全部账本隐藏并清除其 allow/override/旧资产侧策略行，恢复视为新增，按恢复时逐账本自动加入开关加入或排除，所有关可零关联。实现将归档状态与关联清理放进事务；记账/AI当前目录和账本资产列表排除归档项，账本未来开关与其他资产保持不变，过期草稿由策略修订拒绝。详情流水筛选改为“全部账本 + 所有当前账本”（不依赖历史流水/可用关联），无历史时正常空态；移除未关联选项，旧删除账本选择回退全部，所有账本显示仍包含无效账本引用的历史。直接测试源码已改，`scripts/verification-device-groups.ps1` 组预期更新为 main-layout 44、asset-groups 34、record-db 36；尚未验证。
- 12-25 的[识图金额解析、清晰展示图与跨视图图片生命周期](../task/ai-image.md)、[本机分类建议、待补充卡片重构与行交互](../task/ai-confirmation.md)、只读查询结果默认折叠与同轮连续查询合并入口，以及会话入口/空会话复用/去自动欢迎占位/按最后真实消息时间排序、引导词/上下文压缩设置、助手内本机上下文设置确认流程、模型窗口可选元数据解析、会话自动归档与手动重命名/归档/取消归档/删除已有源码改动，尚无对应构建、JVM 或设备结果。旧 APK 不代表当前工作树。
- 真实 API、系统选图、展示图清晰度/裁切/全屏查看、缩略图渲染与清理、窄屏深浅色与大字体、输入法、无障碍和当前设备清单待授权验证；新增弹窗、资产面板与账本管理 Android 仪器测试源码已登记、未运行（含更新后的 `LedgerSetupFormTest` 与新增 `LedgerManagementFragmentTest`）。账本列表/账户范围保存/合并删除路径未验证。语言切换轻微闪屏待复核。
- 历史依据：[原快照](../archive/current-snapshot-history-2026-12.md)、[设备验证记录](../archive/2026-12-21-build-test-verification.md)。
