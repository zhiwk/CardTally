# 资产、余额历史与名称

## 范围

资产、余额历史与名称。规则定位：business_rules §7、11、12；asset-balance-history、card-bank-identity。

## 必读源码

`AssetFragment`、`AssetRecordsFragment`、`AssetWriteRepository`、`AssetHistoryRepository`、`AssetHistoryAdapter`、`RecordAssetDisplay`。

## 约束

- 资产全局管理、按 ID 维护单份余额；账本过滤只影响列表与同范围概览，不改余额。新增含复制、手动调余额与前后值事件同事务。元数据或普通记账不写事件。只读、不计收支、不补造；联合 SQL 游标分页，不用假账单。归档时间只记录真实操作，旧值为未知并稳定排序；归档资产全局隐藏且清除其账本可用关联行，恢复后按各账本当下的未来资产自动加入开关决定可用范围，不改身份、余额、历史或其他资产策略；删除按全局严格引用保护。
- 账单、搜索、统计、日历与转账两端按不可变 ID 解析最新名称（含归档），缺失回退快照；不按名绑定或改历史。资产详情筛选器显示全部现存未归档账本（按现有顺序），不受资产可用关联/历史有无影响；归档账本不单列，旧选中归档后回退全部。全部仍含归档账本及无效 ledger ID 的历史；已删除账本筛选也回退全部。分页刷新同步名称映射，流水筛选只影响读取显示。
- 资产新建/编辑、资产列表菜单、资产详情与归档详情均不选择、不展示适用账本，也不提供关联弹窗或引导；资产页按账本过滤总额/列表与资产详情流水仅改变展示，不改全局余额或关联。资产页余额仍受隐私显隐控制；账本新建/编辑是唯一关联入口。归档详情保留全局读取/恢复/删除保护，恢复关联按当前账本未来加入策略重建，核对[旧版本恢复](backup.md)。

## 测试入口

AssetBalanceHistoryTest、AssetHistoryAdapterTest、AssetRecordsRefreshTest、RecordAssetDisplayTest、DatabaseHelperAssetGroupTest、AmountKeypadRenderTest。
