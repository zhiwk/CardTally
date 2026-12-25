# 关于、更新、诊断与统计

## 范围

关于、更新、诊断与统计。规则定位：about-github-updates、launch-analytics；release.yml。

## 必读源码

`AboutFragment`、`GitHubRelease`、`AppUpdateViewModel`、`AppDiagnostics`、`DiagnosticJournal`、`LaunchAnalytics`。

## 约束

- 更新核对包名、签名、渠道资产和 FileProvider。发布 versionCode 严格递增，读取正式标签及 cardtally-release-metadata；仅 v0.0.9/9 可作历史基线，禁止从名称推断，元数据不可用或标签/草稿不符则停。
- 诊断默认关闭，关闭保留记录，手动导出/清空。仅固定枚举、安全位置、临时编号、耗时与 HTTP 方法/状态；禁 Logcat、异常原文、网址、凭据与业务内容。日志和开关排除所有备份。云预检与确认分次跟踪，采样保留末次失败。
- 仅配置写入 Token 的正式包提供启动统计，缺值默认开，尊重关闭；每进程首次前台一次，仅随机安装标识、事件 UUID、时间、版本与渠道，不带财务、聊天、照片或硬件标识。

## 测试入口

GitHubReleaseTest、DiagnosticJournalTest、CloudDiagnosticTraceTest、LaunchEventTest。
