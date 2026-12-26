# 重复记账与改期

## 范围

重复记账与改期。规则定位：business_rules §13；备份模块。

## 必读源码

`RecurringRecordEditFragment`、`RecurringRecordRepository`、`RecurringProgress`、`RecurringScheduleCalculator`。

## 约束

- 改期与执行同时核对 save/processOccurrence。独立进度无行表示未知，旧任务不能从游标推断已执行或补记今天以前；涉及今天由用户确认起点，取消不保存。
- 不重复执行已记日期，目标月不存在的日期跳过；任务账本与当前账本独立。账本归档暂停并保存模板原启停状态，重复执行/最近到期任务查询排除归档账本；恢复原子恢复启用状态，归档期间已到期任务按现有补记规则处理。核对[资产选择器](asset-picker.md)、[账本归档决策](../requirements/decisions/2026-12-26-ledger-archive-lifecycle.md)及[进度合并](backup.md)。

## 测试入口

RecurringScheduleCalculatorTest、RecurringWorkerPolicyTest、DatabaseHelperRecurringRecordTest、RecurringAccountAvailabilityTest、BackupArchiveManagerTest。
