# 完整备份、恢复与兼容

## 范围

完整备份、恢复与兼容。规则定位：complete-backup-boundary / 范围、合并规则及扩展。

## 必读源码

`BackupArchiveManager`、`DataTransferManager`、`BackupPreferenceTypes`、`DatabaseHelper`。

## 约束

- 本机密码保护，含保存的 AI Key、聊天、设置、图库和账单照片。备份密码、撤销缓存、重置标记、AI 审计、诊断、统计与本机兼容标记排除。新增偏好核对类型白名单及旧格式导入。会话归档状态以可选顶层字段保存，保持 v5 会话行形状；旧备份不恢复归档、已有会话保留本机状态。识图见[展示图](ai-image.md)。
- 校验完整性与引用，缺附件或不支持版本不得报成功。回滚预检后确认，正式合并重验；仅严格空白种子可移除。来源实例+条目 ID 往返幂等，重建引用，不按名或内容合并，不传播删除，允许修补丢失照片。
- 已有设置保留同键，映射 ID；初始安装采用备份。双方余额变化默认取消，显式选备份余额后重做预检。旧分类 ledger_id 仅兼容，不能改挂真实引用。
- 兼容旧 JSON（无照片）、ZIP v2/v3 缺余额表，v4 起映射余额历史不叠加差额；v5 重映射会话账本，旧归属留空。v7 保存真实资产归档时间，v8/JSON v4 保存迁移完成后的双向资产策略和显式关联 override；ZIP v9/JSON v5 往返保存账本归档时间及重复任务归档前启停状态，拒绝只有归档账本的备份，状态不同的同名账本不得静默合并。旧 ZIP v2-v8 与 JSON v1-v4 缺少账本归档字段时按未归档兼容；旧策略/资产组隔离规则仍不恢复。完整/云同快照携带 v5 可选 recurringProgress，只写新任务，既有进度不覆盖，缺失视为未知。

## 测试入口

BackupArchiveManagerTest、DataTransferManagerTest、BackupRecordBalanceMergeTest。
