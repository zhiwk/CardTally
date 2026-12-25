# 资产、余额历史与名称

## 范围

资产、余额历史与名称。规则定位：business_rules §7、11、12；asset-balance-history、card-bank-identity。

## 必读源码

`AssetFragment`、`AssetRecordsFragment`、`AssetWriteRepository`、`AssetHistoryRepository`、`AssetHistoryAdapter`、`RecordAssetDisplay`。

## 约束

- 资产全局管理、按 ID 维护单份余额；账本过滤只影响列表与同范围概览，不改余额。新增含复制、手动调余额与前后值事件同事务。元数据或普通记账不写事件。只读、不计收支、不补造；联合 SQL 游标分页，不用假账单。归档时间只记录真实操作，旧值为未知并稳定排序；删除按全局严格引用保护。
- 账单、搜索、统计、日历与转账两端按不可变 ID 解析最新名称（含归档），缺失回退快照；不按名绑定或改历史。分页刷新同步名称映射，资产流水保留账本归属。
- 资产“适用账本”编辑入口只放在编辑资产页（仅编辑已有资产显示，点击打开双向可用范围面板，确认保存后立即生效并刷新摘要；新建资产默认全部账本且不增加必填步骤）；资产详情的范围摘要可打开只读账本名单，不提供编辑写入；资产首页长按菜单与详情更多菜单不提供独立范围编辑入口，账本管理仍可设置该账本的可用账户。归档详情保留只读限制、适用账本和全局删除保护，核对[旧版本恢复](backup.md)。

## 测试入口

AssetBalanceHistoryTest、AssetHistoryAdapterTest、AssetRecordsRefreshTest、RecordAssetDisplayTest、DatabaseHelperAssetGroupTest。
