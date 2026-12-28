# 搜索结果与排序分页

## 范围

普通账单搜索、时间/金额排序与按需分页。规则定位：`business_rules.md` §5。

## 必读源码

`SearchFragment`、`database/DatabaseHelper`、`database/RecordReadRepository`、`adapter/DateGroupAdapter`、`fragment_search.xml`。

## 约束

- 每次新进入搜索默认时间排序；同一搜索的重建保留排序状态。时间排序沿用现有查询与日期组展示。
- 金额排序以完整日期组分页，先按当日最大记录发生额绝对值降序、日期降序排列日期组；组内按发生额绝对值、日内排序值和记录 ID 降序稳定排列。支出、收入和转账均按记录发生额比较，不按正负号或收支净额抵消。
- 金额排序仍展示日期，但隐藏每日支出/收入汇总；顶部日期范围与整体收支总额、搜索匹配和账单卡片不变。

## 测试入口

`DatabaseHelperTodayRecordsPagingTest`：金额排序的同日/同额/混合类型稳定性与完整日期组跨页覆盖。验证授权和执行范围见[验证模块](verification.md)。
