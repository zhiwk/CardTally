# AI 账单工具与结构化分析

## 范围

AI 账单工具与结构化分析。规则定位：ai-record-tools、ai-structured-record-analysis；business_rules §3 已废弃。

## 必读源码

`RecordToolProtocol`、`RecordToolClient`、`AiRecordAssistant`、`AiRecordEngine`、`AiRecordAuditStore`、`AiRecordAnalysis`、`RecordReadRepository`、`AiToolCardRenderer`。

## 约束

- 账单工具默认关闭；账本/资产管理未注册。按轮限制注册并在执行层复验。每轮最多成功写一条；复用 RecordWriteValidator 和事务，审计从提议到终态。切账本、会话、配置、取消、销毁、迟到回调不得续写或重复执行。
- 只有已授权且本机从用户原文判明统计意图和范围，才允许 analyze_records；结构化全轮禁用选项、分页及单条读取。最高/最低共用门禁与操作匹配，缺期间或核心餐饮否定先澄清。逐笔查询和建议保持独立权限。
- 本机限制日期、类型、排名和用户明确过滤，餐饮使用完整本地支出叶子路径。后台可取消的单条参数化 SQL 限制候选，不循环拉页或占长写事务；最少结果外发，历史剥离统计详情。
- 卡片取真实操作快照；新增/修改详情只在当前会话账本一致、行存在且原始指纹匹配时打开。删除不跳转。成功回复折叠保留风险、确认与显式分析需求，回执、备注和前后快照不进入模型上下文。

## 测试入口

RecordToolProtocolTest、RecordToolClientTest、AiRecordEngineTest、AiRecordAnalysisTest、AiRecordAdviceTest。
