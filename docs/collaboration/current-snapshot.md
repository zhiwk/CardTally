# 当前有效状态 · 2026-12-29

覆盖式更新，不追加历史；历史见 archive 与 git log。这里区分工作树清单与已执行结果。

## 构建与验证

- R15 当前送测源码的 verification Debug 主 APK SHA-256：`2afd5f9a749644f9eccbfaac14f687dc4cacd49b572dbfc93e626d11d5c181ff`。送测前源码摘要 `app/build/reports/verification/submission-source-before-r15-20261229.json` 内部指纹为 `4ac45f756147ec5ec3fc09f39cfe137d955df46918eed64b7b451414faa10548`；构建后复核一致。摘要和 APK 均标记基线提交 `08fcca925d3b2d92c715cca02a5fe61597134ef2`、构建时工作树有未提交改动，摘要文件与调试日志只保存在本机验证目录，不提交。
- R15 Android 17 隔离设备全量 14 组 **435/435 PASS**；日常 JVM 强制重跑 **406/406 通过**。这些结果覆盖本轮送测源码；验证记录仅为本机证据。

## 当前测试清单（静态口径）

- `app/src/test/`：本轮 JVM 实际 **406 项通过**；静态源码计数与实际执行数口径不同。
- `app/src/androidTest/`：14 组静态预期 435 项，R15 全量 **435 项通过**。资产头部筛选新增 2 项、账本相关源码新增 7 项、AI 请求超时偏好新增 1 项、搜索金额排序与完整日期组分页新增 2 项；统计周期、locale 日期格式与账本状态回归对应 main-layout 加 2、screen-state 加 1；AgentReasoningMessageTest 新增 1 项旧澄清卡在新用户轮次后的失效回归。修正上一快照中 `DatabaseHelperLedgerArchiveTest` 同时计入 ledger-db 与 asset-groups 的重复统计。
- agent 108、amount-render 10、ledger-form 18、main-layout 48、record-layout 12、record-sheets 5、screen-state 12。
- asset-groups 42、category-db 24、record-db 39、session-recurring-db 44、ledger-db 12、backup-db 38、preferences 23。

## 未验证与发布状态

- R15 已完成隔离真机全量与 JVM 强制重跑；设备清单 14 组 435/435、JVM 406/406 均通过。verification Debug APK 不是正式签名 Release APK；GitHub Release workflow 的独立 JVM 门禁、签名 Release 构建与草稿核验仍须发布流程执行。
- 本轮改动覆盖 AI 账单/目录/会话、AI 请求超时、统计周期及年月滚轮日历、账本资产/搜索排序、备份导入及相关 UI/稳定性回归。未调用真实 AI API；第三方服务行为、不同设备字体/IME/读屏及未被测试覆盖的交互仍不能由本轮通过结果推定。
- 历史依据：[原快照](../archive/current-snapshot-history-2026-12.md)、[设备验证记录](../archive/2026-12-21-build-test-verification.md)。
