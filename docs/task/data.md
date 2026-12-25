# 业务规则、数据库与账本

## 范围

业务规则、数据库与账本。规则定位：business_rules §1、5、7、9；ledger-asset-groups。

## 必读源码

`database/DatabaseHelper`、`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager`、`LedgerWriteRepository`、`RecordWriteRepository`、`RecordWriteValidator`。

## 约束

- 保留 DatabaseHelper 兼容门面。按受影响的记录、账本或资产池追查读写仓库、模型与调用页；升级须覆盖旧库，不得清库代替迁移。
- 写入、编辑、删除与撤销保持事务及余额回滚对称，转账与手续费分别核算。跨账本合并核对资产池作用域、归属、引用与备份映射。
- 查询保持时间范围、分页、索引和稳定顺序；不要在行绑定时查库。

## 测试入口

DatabaseHelperBetaSchemaTest、DatabaseHelperRecordDeletionTest、DatabaseHelperTransferFeeTest、DatabaseHelperAssetGroupTest。
