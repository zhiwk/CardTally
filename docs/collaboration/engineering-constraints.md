# 工程约定

架构、业务门槛、验证授权与交付标准见 [AGENTS](../../AGENTS.md)，按[任务索引](../index.md)查受影响文件簇。

- 页面沿用 `*Fragment.kt`，适配器、模型与工具分别放 `adapter/`、`model/`、`util/`。
- 布局沿用 `fragment_*`、`item_*`、`dialog_*`。颜色、尺寸、卡片与排版优先复用 `res/values/` 资源，避免在布局或 Kotlin 硬编码 token。
