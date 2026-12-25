# 页面、主题、图片与图标

## 范围

页面、主题、图片与图标。规则定位：根 DESIGN 分册索引；dark-appearance、wallpaper-appearance。

## 必读源码

`ThemeHelper`、`ThemeColorHelper`、`MainActivity`、`AppearanceSettingsFragment`、`WallpaperHelper`、`LauncherIconHelper`、`LauncherIconPolicy`。

## 约束

- 先定位目标 Fragment、布局、Adapter、values 与 values-night。纯色缺省/非法回浅色；图片模式独立配色默认深色。夜间处理后、加载布局前应用覆盖，保留滚动 ID；切换前保存共用透明度，键盘不重裁背景。
- 导入限 32MB，本地采样与方向归一，新增私有文件，原子保存合法选择 ID；无标记延用旧自选图。保护默认图固定 ID 与顺序；取消失败保留原选择。核对备份白名单与恢复类型。
- 桌面图标仅手动固定白/深 0/1，旧 2/3 含备份首次读取看 LauncherDark 是否显式启用并固化；缺失/未知白底。只备份模式。非配置重建停止时同步本包别名，不禁用 MainActivity；支持批量时批量，否则先启再禁，失败回滚。不常驻或承诺立即刷新。

## 测试入口

ThemeResourceParityTest、ThemeHelperTest、MainActivityThemeApplicationTest、LauncherIconPolicyTest。
