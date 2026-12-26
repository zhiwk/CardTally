# 业务规则、数据库与账本

## 范围

业务规则、数据库与账本。规则定位：business_rules §1、5、7、9；global-assets-ledger-availability。

## 必读源码

`database/DatabaseHelper`、`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager`、`AssetAvailabilityRepository`、`LedgerWriteRepository`、`RecordWriteRepository`、`RecordWriteValidator`。

## 约束

- 保留 DatabaseHelper 兼容门面。按受影响的记录、账本、全局资产及兼容策略追查读写仓库、模型与调用页；升级须覆盖旧库，不得清库代替迁移。账本是唯一关联管理 UI；资产侧历史策略/兼容数据不能因入口移除而清理或重置。
- 写入、编辑、删除与撤销保持事务及余额回滚对称；收支按有效关联校验，转账按全局活跃资产校验并分别核算手续费。SQLite v51 既有迁移不因本次 UI 决定改写。归档事务移除资产的每本账本 allow/override 和旧资产侧策略；恢复事务按恢复当下逐账本未来自动加入策略重建关联，关闭时不因旧手动 allow/override 继续加入，全部关闭允许零关联。资产可用检查、账本活跃资产列表、记账及 AI 当前目录均排除归档资产；资产归档状态和策略 revision 参与陈旧账本预览复验。保留身份、余额、历史、其他资产和账本未来开关。
- 查询保持时间范围、分页、索引和稳定顺序；不要在行绑定时查库。

## 测试入口

DatabaseHelperBetaSchemaTest、DatabaseHelperRecordDeletionTest、DatabaseHelperTransferFeeTest、DatabaseHelperAssetGroupTest、LedgerSetupFormTest、RecurringAccountAvailabilityTest、DataTransferManagerTest、BackupArchiveManagerTest。
