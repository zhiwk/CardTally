# 待补充卡与新增预览编辑

## 范围

待补充卡与新增预览编辑。规则定位：ai-record-clarification / 边界；ai-create-preview-local-edit。

## 必读源码

`AiRecordClarification`、`AiRecordAssistant`、`AiRecordAnalysis`、`AiRecordEngine`、`AgentFragment`、`AiClarificationCardRenderer`、`AiClarificationPickerSheets`。

## 约束

- 工具开启且本机识别明确单笔新增才解析专用 cardtally-clarification 围栏 v1/create_record；普通 JSON、历史和展示层不解析。非法降级。简单新增不自动查账户、分类、重复；约数、支付渠道即使直接 create 也先澄清，不猜账户、不自动选无资产。
- 仅本视图最新建议在十分钟内、同会话/账本/配置、工具开且非发送中有效，每个选择回调重验。密钥与派生值不落卡。自然语言补充开启新轮、旧卡立即失效，仅明确字段补充沿用一次意图。
- 文字建议仅用当前原文与本机目录，否定优先，去商户名再判商品，多候选不预选。识图候选按完整叶子路径匹配，平台提示不得覆盖商品语义，无匹配仍可浏览全量目录。两种来源的预填边界见[待补充卡决策](../requirements/decisions/2026-12-24-ai-record-clarification.md#边界)。
- 待补充卡充分使用聊天内容宽度，状态/剩余数量、标题/金额、日期类型分类分层，字段标签与值/操作分行；去掉装饰图标、嵌套描边边框和卡片上的重复本地候选列表，候选只在分类选择器内排序/展示，长文本均衡换行不孤字。可操作的缺失字段整行可点、可聚焦，带无障碍提示。缺类型时禁用分类与候选，缺转出时禁用转入，提示先选前置字段。仅针对[识图卡](ai-image.md)，切换类型清除全部分类选择与建议，切回支出须用户点选真实叶子。
- 约数需确认；卡片不外发。完成后 prepare、审计提议、原生确认；写入、成功审计与本地回执同事务。
- 只允许新增在同一底表编辑。放弃恢复原方案，完成后重新 prepare 校验余额和共享快照，拒绝旧提议，换新指纹与审计再确认。防双击，返回/滑退取消。编辑后只落本机回执并终止，不续发工具结果或把编辑值送入历史。

## 测试入口

RecordClarificationTest、AgentSendLifecycleTest、AiRecordEngineTest、AgentReasoningMessageTest。
