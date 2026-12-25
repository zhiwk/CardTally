# 文案与国际化

## 范围

文案与国际化。规则定位：DESIGN / Bilingual and enlarged-text rules。

## 必读源码

`LanguageHelper`、`values/strings.xml`、`values-en/strings.xml`、`SettingsFragment`、`MainActivity`。

## 约束

- 沿用应用级 locale，勿另建语言状态。同步中英文同名资源、格式参数、分文件字符串和无障碍标签，检查目标布局与 Fragment。
- 语言切换需保留页面状态；闪屏排查同时看 activity_main.xml、窗口主题与重建时序。

## 测试入口

LanguageHelperTest、RecordRowLayoutMeasurementTest、ThemeResourceParityTest。
