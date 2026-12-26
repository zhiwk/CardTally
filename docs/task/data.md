# 业务规则、数据库与账本

## 范围

业务规则、数据库与账本。规则定位：business_rules §1、5、7、9；global-assets-ledger-availability、ledger-archive-lifecycle。

## 必读源码

`database/DatabaseHelper`、`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager`、`AssetAvailabilityRepository`、`LedgerWriteRepository`、`RecordWriteRepository`、`RecordWriteValidator`。

## 约束

- 保留 DatabaseHelper 兼容门面。按受影响的记录、账本、全局资产及兼容策略追查读写仓库、模型与调用页；升级须覆盖旧库，不得清库代替迁移。账本是唯一关联管理 UI；资产侧历史策略/兼容数据不能因入口移除而清理或重置。
- 写入、编辑、删除与撤销保持事务及余额回滚对称；账单删除/撤销事务按账单实际 ledger ID 复验活跃状态，归档账本拒绝时在任何账单/余额/撤销项清理前返回；撤销条目创建与恢复沿用原 ledger ID。收支按有效关联校验，转账按全局活跃资产校验并分别核算手续费。原 SQLite v51 迁移不改写；v52 仅增加账本归档时间与重复任务归档前启停状态。账本批量合并/归档/删除事务内复验完整 ID 集、至少一本未归档账本及预览中的来源账单/重复任务数，任一不符整批回滚；删除另复验按资产 ID 计算的所选/保留账本记录引用、显式范围关联、共享池影响和未来自动纳入策略（无行是隐式默认开启），不显示金额；旧 `ledger_shared_assets` 兼容行保留且不参与当前有效可用性。归档保留历史、关联、余额和 AI 会话归属，重复任务按归档前状态暂停/恢复；删除沿用既有级联与保护规则。当前账本仅在事务成功后回退到未选中有效账本。资产详情流水筛选只列全部现存未归档账本；归档账本旧选中回退全部，全部仍保留归档历史及缺失/无效 ledger ID 记录。资产归档仍移除其每本账本 allow/override 和旧资产侧策略；恢复资产按恢复时逐账本未来自动加入策略重建关联，关闭时不因旧手动 allow/override 继续加入，全部关闭允许零关联。资产可用检查、账本活跃资产列表、记账及 AI 当前目录均排除归档资产；资产归档状态和策略 revision 参与陈旧账本预览复验。保留资产身份、余额、历史、其他资产和账本未来开关。
- 查询保持时间范围、分页、索引和稳定顺序；不要在行绑定时查库。

## 测试入口

DatabaseHelperBetaSchemaTest、DatabaseHelperRecordDeletionTest、DatabaseHelperTransferFeeTest、DatabaseHelperAssetGroupTest、DatabaseHelperLedgerArchiveTest、LedgerManagementFragmentTest、LedgerSetupFormTest、RecurringAccountAvailabilityTest、DataTransferManagerTest、BackupArchiveManagerTest。
