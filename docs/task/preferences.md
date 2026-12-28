# 偏好设置、启动与返回

## 范围

偏好设置、启动与返回。规则定位：light-ux-preference-state-contract；DESIGN / Startup destination preference。

## 必读源码

`SettingsFragment`、`fragment_settings_v2.xml`、`SettingsRowLayout`、`SettingsChoiceMenu`、`StartupDestinationPreferences`、`QuickAddHelper`、`MainActivity`、`AiAssistantSettingsHelper`、`BackupPreferenceTypes`。

## 约束

- quick_add_prefs/startup_destination 新字符串优先；缺失时旧 quick_add_enabled=true 承接 add_record，否则 ledger。读写刷新归一两键，保留旧布尔镜像与备份类型，不保留两个开关。
- 只有无恢复状态的冷启动应用首页，明确 Intent 优先。记一笔沿用模式。agent 只在 AI 开启时有效；关闭永久回退 ledger，重开不自动改回。冷启动直接进入 agent 时按“每次进入新建会话”设置创建内存临时空会话；关闭该设置时沿用最近真实会话。重建只恢复原会话/草稿，不重复创建 SQLite 空行。
- AI 先隐藏底栏，保留真实来源，连点只入栈一次；抽屉/弹窗先关闭，系统与顶部返回共用逻辑，无来源回账单。冷启动不聚焦、不发送。重建恢复抽屉与滚动，安全区取 IME 和系统栏最大值。
- 设置结果与说明分列，保留 ID、全文、开关回调。菜单按可见窗口实测，优先完整下放，否则取较大侧，同高向下；不足一项回退窗口内。溢出才定位选项，锚点离屏或销毁关闭。
- “我的”由 `SettingsRowLayout` 按用途组装：账本/分类/资产 → 记账偏好 → 展示/启动 → AI → 备份 → 应用行为/统计 → 关于。完整备份导入/导出与云备份同组；AI 页集中入口/会话、自动归档、提示词/上下文、请求超时、模型服务和账单权限/日志，不改变保存与返回行为。

## 测试入口

SettingsChoiceMenuGeometryTest、SettingsRowLayoutTest、AiNavigationStyleTest、AiAssistantSettingsHelperTest。
