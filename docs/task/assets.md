# 资产、余额历史与名称

## 范围

资产、余额历史与名称。规则定位：business_rules §7、11、12；asset-balance-history、card-bank-identity。

## 必读源码

`AssetFragment`、`AssetRecordsFragment`、`AssetWriteRepository`、`AssetHistoryRepository`、`AssetHistoryAdapter`、`RecordAssetDisplay`。

## 约束

- 新增含复制、手动调余额与前后值事件同事务。元数据或普通记账不写事件。只读、不计收支、不补造；联合 SQL 游标分页，不用假账单。共享按资产 ID 读，归档保留、删除级联。
- 账单、搜索、统计、日历与转账两端按不可变 ID 解析最新名称（含归档），缺失回退快照；不按名绑定或改历史。分页刷新同步名称映射，资产流水保留账本归属。
- 归档详情保留只读限制、归属和删除保护，核对[旧版本恢复](backup.md)。

## 测试入口

AssetBalanceHistoryTest、AssetHistoryAdapterTest、AssetRecordsRefreshTest、RecordAssetDisplayTest。
