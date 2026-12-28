# 任务总索引

按主题选一行，进入模块的「必读源码」「约束」「测试入口」。仅追踪涉及的分支。Kotlin 文件按名称在 `app/src/main/java/com/example/cardtally/` 下检索（省略 .kt），资源在 `app/src/main/res/`，测试在 `app/src/{test,androidTest}/`。决策短名在 `docs/requirements/decisions/` 搜索。

| 主题与入口 | 先定位 | 规则或章节 |
| --- | --- | --- |
| [AI 助手、API 与会话](task/ai-chat.md) | `AgentFragment` | ai-session-history、api-model-discovery、ai-thinking-effort |
| [待补充卡与新增预览编辑](task/ai-confirmation.md) | `AiRecordClarification` | ai-record-clarification / 边界；ai-create-preview-local-edit |
| [单图识别与展示图](task/ai-image.md) | `AgentFragment` | ai-single-image-record / 范围、未授权；待补充卡模块 |
| [AI 账单工具与结构化分析](task/ai-tools.md) | `RecordToolProtocol` | ai-record-tools、ai-structured-record-analysis；business_rules §3 已废弃 |
| [页面、主题、图片与图标](task/appearance.md) | `ThemeHelper` | 根 DESIGN 分册索引；dark-appearance、wallpaper-appearance |
| [共享资产选择器与转账](task/asset-picker.md) | `AssetPickerSheetFragment` | business_rules §9–11；DESIGN / Default expense/income asset picker |
| [资产、余额历史与名称](task/assets.md) | `AssetFragment` | business_rules §7、11、12；asset-balance-history、card-bank-identity |
| [完整备份、恢复与兼容](task/backup.md) | `BackupArchiveManager` | complete-backup-boundary / 范围、合并规则及扩展 |
| [分类目录、编辑与合并](task/categories.md) | `DefaultCategoryCatalog` | business_rules §2、8；merged-category-catalog、manual-category-merge |
| [云备份、自动调度与二维码](task/cloud.md) | `CloudBackupFragment` | cloud-backup / WebDAV 配置二维码；完整备份模块 |
| [业务规则、数据库与账本](task/data.md) | `database/DatabaseHelper` | business_rules §1、5、7、9；global-assets-ledger-availability、ledger-archive-lifecycle |
| [文案与国际化](task/localization.md) | `LanguageHelper` | DESIGN / Bilingual and enlarged-text rules |
| [底部菜单、排序与预览](task/navigation.md) | `MainActivity` | DESIGN / Navigation shell、Bottom navigation style preference |
| [关于、更新、诊断与统计](task/operations.md) | `AboutFragment` | about-github-updates、launch-analytics；release.yml |
| [账单、统计与浮动操作](task/overview.md) | `LedgerFragment` | ledger-month-pager、week-start-day；DESIGN / Statistics donut、Floating action button |
| [偏好设置、启动与返回](task/preferences.md) | `SettingsFragment` | light-ux-preference-state-contract；DESIGN / Startup destination preference |
| [记一笔、编辑与页内新增分类](task/records.md) | `AddRecordFragment` | business_rules §9–11；optional-record-assets |
| [重复记账与改期](task/recurring.md) | `RecurringRecordEditFragment` | business_rules §13；备份模块 |
| [搜索结果与排序分页](task/search.md) | `SearchFragment` | business_rules §5；搜索金额排序与完整日期组游标 |
| [构建、安装、测试与真机截图](task/verification.md) | `app/build.gradle` | AGENTS / 构建、测试与运营安全；串行验证指南 / 执行授权 |
| [视觉规范](../DESIGN.md) | 对应 Fragment、layout 与 values | 分册索引 → 相关组件或页面 |
| [产品方向与信息架构](../AGENTS.md#opc-工作方式) | MainActivity、目标页面 | requirements/plans 中对应计划与 IA |
| [用户指南与公开说明](../README.md) | 目标功能入口、app/build.gradle | 使用指南、数据与隐私 |
| [交接与验证状态](collaboration/current-snapshot.md) | 对应测试、设备分组脚本 | 未验证与待办 |
| [文档协作](collaboration/document-rules.md) | scripts/check-doc-budget.py | 文档维护规则与预算 |
