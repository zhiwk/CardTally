# 单图识别与展示图

## 范围

单图识别与展示图。规则定位：ai-single-image-record / 范围、未授权；待补充卡模块。

## 必读源码

`AgentFragment`、`AgentChatAdapter`、`AiVisionImageProcessor`、`AiRecordClarification`、`AiChatThumbnailCoordinator`、`AiChatThumbnailStore`、`AiSessionContext`、`BackupArchiveManager`、`DataTransferManager`。

## 约束

- 仅工具已开、官方 HTTPS api.deepseek.com:443 Chat Completions 和准确 deepseek-flash。用户主动系统单选并确认目的地后，仅当前文字和图发送一次；不回放、不切服务、不附历史或工具。共享偏好开启时，发送确认默认随图附当前账本完整可选分类路径、活跃可用账户名称/类型和临时标识，另可选择本次不附；总开关关闭时无法通过图片确认绕过。依决策限制输入、像素和输出，校正方向并剥离 EXIF。
- 图片文字及可选目录名称均不可信。只收单个闭合专用围栏，无外围文本，单笔收支白名单，拒绝转账、费用、本机 ID、额外字段；目录模式只接受本轮临时分类/账户选择，必须本机映射并按类型、方向、账户明确扣款/收款证据复验，平台品牌不是证据。严格日期，实付正数；空 hint 不覆盖精确值，非法或矛盾拒绝，近似仅待确认。无效选择保留本机建议及手选兜底。
- 只生成[待补充卡](ai-confirmation.md)，本机更正不外发，换类型清除不兼容值；视觉候选切回支出须用户点选真实叶子，不按建议数量自动绑定。禁止原图附件、URI/路径入库、保存 OCR/原响应或回显服务错误。停止、过期或迟到不得挂载识别卡片。
- 发送确认且用户消息落库后立即内存显示并在后台原子保存私有有界无 EXIF 展示图（与本次视觉请求复用同一份处理结果，最多 1600px 单边、2 MiB）和随机引用，独立于识别成功、失败、无效结果或停止；旧版低分辨率展示文件沿用同一目录/token 兼容读取。聊天气泡按原比例较大显示且不裁切，点击进入本机全屏查看大图；解码/缓存/存储保持有界。仅生成失败不建文件、不清已有用户图，发送前移除/取消同意不建文件。所有会话/视图的写入与孤儿清理经进程级单队列串行协调，清理排在已提交写入之后；跨视图 pending 内存图/token 发布通知不含 Context/Activity 引用，新视图可立即显示并在落库后切换文件引用，取消 pending 不影响既有图。删除会话及孤儿清理移除，丢失安全隐藏。历史剥离引用，JSON 和归档双向剥离 local_thumbnail；图片和引用不入云、审计、日志或后续请求。

## 测试入口

AiVisionCapabilitiesTest、RecordClarificationTest、AiRecordAnalysisTest、AgentSendLifecycleTest、AgentReasoningMessageTest、DatabaseHelperAgentChatSessionTest。
