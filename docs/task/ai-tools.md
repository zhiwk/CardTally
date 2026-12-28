# AI 账单工具与结构化分析

## 范围

AI 账单工具与结构化分析。规则定位：ai-record-tools、ai-structured-record-analysis；business_rules §3 已废弃。

## 必读源码

`RecordToolProtocol`、`RecordToolClient`、`AiRecordAssistant`、`AiRecordEngine`、`AiRecordAuditStore`、`AiRecordAnalysis`、`RecordReadRepository`、`AiToolCardRenderer`。

## 约束

- 账单工具默认关闭；账本/资产管理未注册。按轮限制注册并在执行层复验。每轮最多成功写一条；复用 RecordWriteValidator 和事务，写入时再次要求会话账本仍未归档；删除/撤销复验账单实际账本并复用原生阻断原因。归档不改会话归属、不重绑授权。审计从提议到终态。切账本、会话、配置、取消、销毁、迟到回调不得续写或重复执行。
- 只有已授权且本机从用户原文判明统计意图和范围，才允许 analyze_records；结构化全轮禁用选项、分页及单条读取。最高/最低共用门禁与操作匹配，缺期间或核心餐饮否定先澄清。逐笔查询和建议保持独立权限。
- 本机限制日期、类型、排名和用户明确过滤，餐饮使用完整本地支出叶子路径。后台可取消的单条参数化 SQL 限制候选，不循环拉页或占长写事务；最少结果外发，历史剥离统计详情。
- 卡片取真实操作快照；新增/修改详情只在当前会话账本一致、行存在且原始指纹匹配时打开。删除不跳转。成功回复折叠保留风险、确认与显式分析需求，回执、备注和前后快照不进入模型上下文。
- 只读查询结果只在展示层默认折叠：单页/多页一致，同消息连续查询合并一个带方向指示入口，可展开原明细再收起；不跨轮合并，不隐藏助手文字、错误、空/状态/选项、待补充与写操作确认，不伪造合计，不改数据库/请求/授权。历史重开、复用与流式更新不串状态。

- 文字目录外发按[资产与分类目录共享决策](../requirements/decisions/2026-12-25-ai-account-category-directory-sharing.md)：独立偏好默认开启即允许目录分享，同时仍要求账单操作开启；仅主动发送的新增/转账及有效补充在请求首轮附当前账本完整叶子路径、正常可用资产名称与类型。首次、服务/配置、账本或目录变化不再弹目录确认；每次请求都读取当前目录并复验当前服务/会话/账本、工具开关、目录指纹和分享偏好。归档资产不进入可选目录；临时标识本机映射复验，目录负载不含历史行，写回给模型的成功回执不含本机 ID。闲聊/查询不附目录；超预算不截断冒充完整，关闭分享保留原路径。
- 所有工具续轮请求沿用 AI 配置页同一组超时，并在每个 HTTP 请求开始时快照；单次总超时独立限制该请求，不跨工具轮累计。

## 测试入口

RecordToolProtocolTest、RecordToolClientTest、AiRecordEngineTest、AiRecordAnalysisTest、AiRecordAdviceTest、AiRecordLocalDirectoryTest、AiRecordLocalDirectoryBoundaryTest、AiAssistantSettingsHelperTest、AgentSendLifecycleTest、BackupArchiveManagerTest。
