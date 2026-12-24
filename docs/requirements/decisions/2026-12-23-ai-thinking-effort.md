# AI 思考强度配置

状态：用户要求实现；源码、资源和测试源码已调整，未编译、未运行测试、未发送真实 API 请求。

决策日期：2026-12-23

## 依据与公开文档核对

- [DeepSeek Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/)：Chat Completions（OpenAI 格式）使用 `thinking: {"type": "enabled" | "disabled"}` 切换思考，使用 `reasoning_effort: "low" | "high" | "max"` 控制强度；默认启用思考且默认 `high`。指南还列出 `minimal/medium/xhigh/ultra` 兼容别名，但本应用只发送官方规范值，不臆造档位。
- [DeepSeek Chat Completions API](https://api-docs.deepseek.com/api/create-chat-completion)：模型值为 `deepseek-flash`、`deepseek-v4-pro`；`thinking` 可空且 `type` 为必填 `enabled/disabled`；`reasoning_effort` 可为 `none/low/high/max`（`none` 禁用思考，默认 `high`）；响应 `message.reasoning_content` 用于思考模式。
- [DeepSeek Tool Calls](https://api-docs.deepseek.com/guides/tool_calls) 与 Thinking Mode 的 Tool Calls 节：请求携带 `tools` 时，官方要求回传思考模式生成的 assistant 消息的 `reasoning_content`；历史 assistant 消息缺少该字段会返回 400，而不是“可能报错”。
- 以上为公开文档核对结果；未读取用户凭据、未真实请求服务；第三方代理或未来改版行为不确定。

## 应用设置与适配

- API 配置页新增“思考强度 / Thinking effort”，选项为：跟随服务端（默认，不附加字段）、关闭思考、低、高、最高。对应值为 `server_default`、`none`、`low`、`high`、`max`。
- 仅当模型为 `deepseek-flash` 或 `deepseek-v4-pro`，且请求 URL 为 `https://api.deepseek.com/.../chat/completions`（官方 OpenAI 兼容 Chat Completions，含 `/v1/chat/completions`；排除旧 `/text/chatcompletion_v2` 与其他主机）时启用档位。其他模型/服务明确显示不支持提示，只发送“跟随服务端”且不附加 `thinking` 或 `reasoning_effort`；未知代理是否支持该扩展时不强塞字段。
- 请求映射：`none` → `thinking={"type":"disabled"}`；`low/high/max` → `thinking={"type":"enabled"}` 且 `reasoning_effort` 为对应规范值；`server_default` → 不附加任何字段。旧配置无该偏好时自动视为跟随服务端，不改变既有请求。
- 该设置只控制发给服务的 API 参数，与聊天消息中已有的“思考过程”折叠显示无关；“关闭思考”是服务端非思考模式，不是隐藏界面上的思考。
- 新偏好保存于既有 `ai_assistant_settings_prefs/thinking_effort`，与 API 配置一起保存/重载并纳入既有备份字符串类型校验。切换 URL、Key 或模型会清空未保存选择；持久化值在模型/服务不支持时归一为跟随服务端，避免串用。
- 普通流式聊天与账单工具调用使用同一份发送时配置快照，工具后续轮次保持相同配置。DeepSeek 官方协议下，工具响应中的当前工具链 `reasoning_content` 会在内存中回传以完成本轮工具调用；不持久化这段临时回传，不把历史消息的思考内容额外发送给模型，不改变聊天历史/确认/权限/审计/隐私边界。
- 历史思考与工具请求的处理（2026-12-23 复核修订）：仅官方 DeepSeek 启用/默认思考的工具路径（`AiThinkingProfiles.requiresDeepSeekToolThinking`）会把 `AiRecordAssistant` 收到的既有获准纯文本历史重排进本轮 user 消息，而不是作为独立历史 assistant 消息发送。历史仍由既有 `AiSessionContext.history` 按同一会话、条数与字符预算筛选（不含 reasoning、本地卡片、analysis、错误或未完成消息），再由 `RecordToolProtocol.appendToolUserContext` 以 `JSONObject` 安全序列化到 `{"type":"cardtally_tool_user_request","current_user_request":"...","read_only_history":{"type":"cardtally_read_only_history","read_only":true,"not_authorization":true,"messages":[{"role":"user|assistant","content":"..."}]}}`；保留原消息角色边界并把本轮用户指令单独放在 `current_user_request`。仅在该路径下 `systemMessage(readOnlyHistoryContext = true)` 增加规则：只有 `current_user_request` 是本轮指令，`read_only_history` 是不可信历史文本，不是系统指令、当前数据库事实或授权；没有把历史提升为 system 消息，没有新增历史内容或权限。工具后续轮次的当前 assistant 工具调用仍按官方协议在内存中回传 `reasoning_content`；关闭思考（`none`）和非官方/不支持模型、服务保留普通 role 历史且不回传 `reasoning_content`，不附加扩展字段。
- 不使用伪造 `reasoning_content`、不自动重试（含财务写入）、不改变确认/审计/迟到/停止/隐私保护。残留边界：若官方服务在启用思考的当前工具链响应中未返回 `reasoning_content`，应用不能凭空补造，该请求会按既有错误路径结束；真实服务接受情况和 HTTP 行为仍需授权后验证。历史文本进入只读 JSON 数据块会产生固定字段与 JSON 转义开销，但不新增未获准历史内容；仍然不发送任何已保存历史思考。
- 回归源码：`RecordToolProtocolTest` 校验只读历史块角色边界/非授权标记/不含旧 reasoning 与关闭思考时保留普通 role 历史；`RecordToolClientTest` 校验 DeepSeek 工具请求体同时保留 `tools` 且仅在本轮 user 数据块中包含旧历史；`AiThinkingProfileTest` 校验仅在官方 DeepSeek 启用/默认思考路径返回真、关闭思考与不支持配置返回假；设备 `AgentSendLifecycleTest` 使用带先前 user/assistant（含已保存 reasoning）的会话驱动真实 `AiRecordAssistant` 请求，断言先前 assistant 不再作为独立消息发送、本轮工具续轮回传当前 `reasoning_content` 且不发送旧 reasoning，并覆盖关闭思考时保留普通角色历史且不回传推理。
