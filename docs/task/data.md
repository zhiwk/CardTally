# 业务规则、数据库与账本

## 范围

业务规则、数据库与账本。规则定位：business_rules §1、5、7、9；global-assets-ledger-availability。

## 必读源码

`database/DatabaseHelper`、`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager`、`AssetAvailabilityRepository`、`LedgerWriteRepository`、`RecordWriteRepository`、`RecordWriteValidator`。

## 约束

- 保留 DatabaseHelper 兼容门面。按受影响的记录、账本、全局资产及双向可用策略追查读写仓库、模型与调用页；升级须覆盖旧库，不得清库代替迁移。
- 写入、编辑、删除与撤销保持事务及余额回滚对称；收支按双向可用范围校验，转账按全局活跃资产校验并分别核算手续费。SQLite v51 升级事务清空旧双方可用策略/白名单与 pair override，所有正常资产默认全部现有及未来账本可用；新库同默认，迁移后手动限制保留，归档恢复走默认可用并保留删除引用保护。账本侧未来账户策略由动态全量策略与正常账户逐对例外表达；变更预览基于有效关联且事务内复验，归档关联须保留，不复制账户或余额。账本合并不复制资产或余额，核对引用、重复任务和备份映射。
- 查询保持时间范围、分页、索引和稳定顺序；不要在行绑定时查库。

## 测试入口

DatabaseHelperBetaSchemaTest、DatabaseHelperRecordDeletionTest、DatabaseHelperTransferFeeTest、DatabaseHelperAssetGroupTest、RecurringAccountAvailabilityTest、DataTransferManagerTest、BackupArchiveManagerTest。
