# 业务规则、数据库与账本

## 范围

业务规则、数据库与账本。规则定位：business_rules §1、5、7、9；global-assets-ledger-availability、ledger-archive-lifecycle。

## 必读源码

`database/DatabaseHelper`、`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager`、`AssetAvailabilityRepository`、`LedgerWriteRepository`、`RecordWriteRepository`、`RecordWriteValidator`。

## 约束

- 保留 DatabaseHelper 兼容门面。按受影响的记录、账本、全局资产及兼容策略追查读写仓库、模型与调用页；升级须覆盖旧库，不得清库代替迁移。账本是唯一关联管理 UI；资产侧历史策略/兼容数据不能因入口移除而清理或重置。
- 写入、编辑、删除与撤销保持事务及余额回滚对称；账单删除/撤销事务按账单实际 ledger ID 复验活跃状态，归档账本拒绝时在任何账单/余额/撤销项清理前返回；撤销条目创建与恢复沿用原 ledger ID。收支按有效关联校验，转账按全局活跃资产校验并分别核算手续费。原 SQLite v51 迁移不改写；v52 仅增加账本归档时间与重复任务归档前启停状态。归档/恢复账本事务复验至少一个未归档账本，保留历史、资产关联、余额与 AI 会话归属；归档时暂停并保存重复任务原启停状态，恢复后准确恢复。账本归档退出日常选择和新增记账/重复写入；资产流水历史筛选包括归档账本。资产归档仍移除其每本账本 allow/override 和旧资产侧策略；恢复资产按恢复时逐账本未来自动加入策略重建关联，关闭时不因旧手动 allow/override 继续加入，全部关闭允许零关联。资产可用检查、账本活跃资产列表、记账及 AI 当前目录均排除归档资产；资产归档状态和策略 revision 参与陈旧账本预览复验。保留资产身份、余额、历史、其他资产和账本未来开关。
- 查询保持时间范围、分页、索引和稳定顺序；不要在行绑定时查库。

## 测试入口

DatabaseHelperBetaSchemaTest、DatabaseHelperRecordDeletionTest、DatabaseHelperTransferFeeTest、DatabaseHelperAssetGroupTest、LedgerSetupFormTest、RecurringAccountAvailabilityTest、DataTransferManagerTest、BackupArchiveManagerTest。
