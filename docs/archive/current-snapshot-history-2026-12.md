# Current Snapshot

## 当前有效快照

- 2026-12-25（AI 聊天已发送图片缩略图、待补充卡可点击缺失行与图像分类提示修复；仅源码、资源、回归源码和文档，未构建、未运行测试/验证命令、未调用真实 API、未读取真实用户图片/财务数据）：用户消息在识图请求成功后保存 app 私有 `filesDir/ai_chat_thumbnails` 的随机 opaque JPEG 缩略图（后台 300px/512KiB 上限、EXIF 定向、无原图/URI/路径/字节入库），气泡内按比例圆角展示并可本地全屏查看；`AiChatMessage.localThumbnail` 仅存本地补充元数据，`AiSessionContext` 清空、后续追问/工具轮不重发，消息删除会话与启动孤儿清理删除文件，文件丢失/旧消息安全隐藏；本地 JSON/归档备份导出与导入剥离 `local_thumbnail` 标记且不导出图片文件。移除识图成功卡重复固定“图片识别结果”文本气泡，保留失败原因/重试。待补充卡所有缺失字段整行改为至少 48dp 可点击/可聚焦的描边控件并带操作提示/箭头，点击直接打开对应既有选择器；分类识别提示作为 Material 分类选择器排序倾向和候选提示（无匹配不阻塞全量浏览），无 ID 提示不预选，用户选中真实叶子后才更新字段/解锁预览；日期/金额回调补回活跃卡片校验。图像 prompt 明确分类按商品/商户/明细用途、平台默认分类仅参考；纯本机完整叶子目录通用排序（包装零售食品/日用品倾向日用购物/购物，熟食/餐饮倾向餐饮），**不新增分类名称外发，仍只发送图与用户文本**；本地映射无匹配给选择入口，不接受外部 ID。扩展 `RecordClarificationTest`/`AiRecordAnalysisTest`/`AgentSendLifecycleTest`/`AgentReasoningMessageTest`/`DatabaseHelperAgentChatSessionTest`/`AiSessionContextTest` 回归源码；设备清单 14 组 / 325 项（agent 82、session-recurring-db 31）。未运行构建/测试/真实 API，运行时 UI/IME/无障碍/真实缩略图渲染待授权验证。

- 2026-12-25（AI 识图解析确定性缺陷修复；仅源码、回归源码和文档，未构建、未运行测试、未调用真实 API）：`RecordClarificationProtocol` 通过共享 `parseMoneyFields` 统一普通 `parse()`/`parseDraft` 与视觉路径的金额/hint 校验：仅非 null、非空且有效的 `amount_hint` 触发近似；`amount_hint:null`/空串/空白不覆盖清晰 `amount`；非空非法金额或 hint、显式 `false` 配非空 hint、`amount` 与不同 hint 冲突均拒绝；hint-only 合法保留为未确认候选，显式 `amount_approximate:true` 与同值 `amount` 转成未确认 `amountHint`，合理缺额仍可补全。`parseVisionSuggestion` 保留单个闭合 `cardtally-clarification` fence、外围必须为空、白名单字段、禁止额外 key/本地 ID/转账/费用，并保留视觉日期/空值/类型额外检查。中英提示词明确实付金额为无负号/货币符号的纯正数字符串且≤2位小数、优惠/原价/券不得作额外字段、日期 `YYYY-MM-DD`、空值用 JSON `null`、单围栏无说明文字及 hint/近似标志约束。扩展 `RecordClarificationTest`（含通用路径、空白、相等近似）与 `AgentSendLifecycleTest` 的完整 schema（含 `amount_hint:null`）、空串、真实 hint、近似冲突、畸形/缺字段/外围文本回归源码；设备清单仍为 14 组 / 322 项。未运行任何构建/测试/真实 API、未读取用户截图/财务数据，运行时结果待授权验证。

- 2026-12-24（本轮本地验证；保留全部未提交修改）：`./gradlew :app:assembleEverydayDebug --no-parallel --console=plain` 构建成功，产物 `app/build/outputs/apk/debug/app-debug.apk`，SHA-256 `860a9e1ccaac86ff809ec2c191a8ac65789ee51f50458bd817a0b18ce6adb321`；无 `pwsh` 时按 `scripts/write-build-info.ps1` 同格式生成 `app-debug.build-source.txt` / `app-debug.build-info.txt`（`source=matched`、`worktree_dirty=true`、commit `64f08f3448e40cd305b0b0ec5b61c4e172914211`）。APK Signature Scheme v2 验证通过，证书 `CN=CardTally` SHA-256 `06ab7f04be1462c67e4b0ab281b43e18beff08f8ad8f5f49e549cf3b31c39187`。`./gradlew :app:testEverydayUnitTest --no-parallel --console=plain` 329 项全通过；`./gradlew :app:compileVerificationDebugAndroidTestKotlin --no-parallel --console=plain` 编译通过。设备测试未运行：`adb devices -l` 无设备、无 `/dev/kvm`、无 emulator/AVD；未执行 `connectedVerificationDebugAndroidTest`，未安装 APK。修复本轮构建/测试问题：英文资源撇号转义、缺失导入/字符串/重复方法、分类排名结果类型转换、“平均每笔”不误判逐笔、比较/对比结构化门禁、明确可选叶子分组与“饭”核心识别、排名问句不误判逐笔，及两处设备测试源码签名。未提交、推送、发布或调用外部服务。

- 2026-12-24（AI 新增预览编辑本机闭环；仅源码、资源、JVM/隔离设备回归源码和文档，未构建或运行验证）：所有 AI `create_record` 原生预览（普通模型/本地补充/图片候选）在同一 half-sheet 提供右上“编辑”；编辑行在相同底部面板原地显示，类型、日期、金额、备注、分类、账户及 transfer 目标/fee 复用本地输入与选择器。放弃恢复原 Plan；完成经 `AiRecordEngine.prepare` 重新校验，刷新快照/余额/共享提醒，原 proposed audit rejected，新的 fingerprint/operation 提案，最终原生确认只写一次。模型提案采用本机修改后预览切本机-only disclosure，确认不续发 tool call/result；本机/视觉候选复用本机确认且更正不外发。修改/删除预览无编辑入口；失效/取消/过期/重复操作不写入。新增 ordinary/local create 编辑后金额/账户余额/取消回退/配置失效与本机单次写入回归源码；设备清单 14 组 / 322 项。未运行测试、构建或服务调用，窄屏/IME/读屏和实时数据库审计事务未实测。

- 2026-12-24（AI 原生新增预览编辑与四项收尾；仅源码、资源、回归源码和必要文档，未构建或运行测试/API）：识图用户附文约数使识别金额仅作 `amountHint`；有效视觉候选在本机卡片中新增紧凑更正入口，金额/日期/类型/备注/分类/账户编辑复用既有对话框和选择器，限制图像类型为收入/支出，切换清除不兼容类别/转账字段，编辑只存本机。原生 create 预览新增标题内“编辑”，同一半屏 sheet 切换紧凑行编辑；放弃恢复进入态，完成后 `AiRecordEngine.prepare` 重建预览/余额/共享快照、终结旧 proposed audit 并按新 fingerprint 建议新 operation。仅最终确认执行写入；本机更改后的模型 create 使用本机 disclosure，确认后不再发模型续轮/工具结果，local/image card 也经相同编辑与本机确认路径；update/delete 预览不显示编辑。结构化排名共享最高/最低意图门禁与 operation 判定，覆盖 “Which bill was the biggest?”、“Which transaction was the smallest?” 和中文近义；缺期间本机澄清、不回落分页。餐饮商户去掉商户词后优先检查明确饮料/零食等消费品类；商户名“小吃”不作为零食，否定意图不给建议，多项候选不预选。回归源码与设备清单 14 组 / 322 项；未运行构建/测试/API，运行时、UI/IME/无障碍仍未证实。

- 2026-12-24（AI 单图识图隔离复核；仅源码、资源、JVM/隔离设备回归源码和文档，未构建、未运行测试或调用 API）：AI Composer 使用 AndroidX 单图 Photo Picker，预览/选择/发送同意/移除/停止/会话与配置失效路径各自门禁；视觉 OkHttp client 禁止 HTTP/SSL 重定向，只接受官方 `https://api.deepseek.com` 标准 HTTPS 443 Chat Completions、精确 `deepseek-flash` 和唯一当前 user message。图片字节流硬限 8 MiB，sample 解码硬限 1600px 单边及 2,097,152 像素；预览和请求都执行 EXIF 8 种方向/镜像变换后重新编码为最多 2 MiB、无 EXIF JPEG，data URL/大 JSON body 在后台构造，取消与状态锁在线性化边界阻止取消后的 enqueue。图像模型原始正文/思考/fence 外文本不进聊天：只接受唯一闭合 clarification fence、无外部正文和白名单字段（type 仅 expense/income，无本地 ID、fee、question/extra key，商户描述最多160字符），消息只保存固定本机状态和解析后的单笔卡片；所有请求失败只给固定本地错误。有效识图卡仅新增紧凑“更正识别”入口，复用金额/日期/类型/分类/账户输入和选择器并提供本机备注编辑；近似用户金额仍是未确认候选，图像卡类型限定收支。新增 `AiVisionCapabilitiesTest`、`RecordClarificationTest`（多笔/额外字段/类型/外围文字）、`AiRecordAnalysisTest`（显式饮料优先与商户名“小吃”排除）、`AgentSendLifecycleTest`（识图更正入口/本机修改、约数金额、确认前零写入、移除/取消/停止/切换迟到响应、EXIF与输入流上限）源码。Agent 设备清单 14 组 / 319 项。未实测系统 Photo Picker、UI/生命周期/真机、设备峰值内存、真实模型服务或 TalkBack。
- 2026-12-24（AI 结构化统计与待补充分类选择复核；仅源码、资源、回归源码和文档，未执行验证）：统计读取由 UI 线程/长事务中的 20 条分页重构为后台独立 `DatabaseHelper` 上的单条参数化 SQLite CTE，数据库内每个期间最多扫描 50,000 原始日期范围记录，仅向 Kotlin 返回小型统计和有限 Top/并列命中；双期间比较单 SQL 语句、最多各 50,000 行、`CancellationSignal` 中止。模型操作/日期/类型/指标/Top N/过滤器按用户原文由本机校验，不明确范围本地澄清；结构化轮的工具注册与执行层均拒绝 `record_options/query_records/get_record` 和写工具，后续工具轮次同样不提供分类/资产选项。审计终态在主线程只落一次，worker/helper独立，切账/会话切换/停止/销毁/过期会取消并丢弃迟到结果。餐饮统计范围由完整本机支出叶子目录解析；“不含餐饮/餐饮以外”没有反向变成餐饮-only 排名，而是本机澄清。沙县小吃等商户推荐匹配所有合理 core meal 叶子（如餐饮与晚餐同时存在则列候选并不预选）；仅完整目录里唯一真实餐饮/晚餐叶子时可见预填，供用户改选。收入/转账/明确其他分类/否定/查询保护；建议不进模型外发，仍需原生确认。待补充类型/分类改用同一 `CategorySheetUi` Material BottomSheet shell，分类复用 `RecordCategoryGroupAdapter`：路径搜索、父级分组、叶子图标/选中、空结果/清除，点击即选且取消不变；账户仍复用原资产选择器，日期/金额沿用原组件。扩展 `RecordClarificationTest`、`AiRecordAnalysisTest`、隔离 `AiRecordEngineTest` 和 `AgentSendLifecycleTest`；当前设备清单 14 组 / 318 项。未运行构建/JVM/设备测试、未安装/提交/调用模型；SQL/UI和真机效果未证实。
- 2026-12-24（AI 本机结构化只读分析独立复核修正；仅源码、测试源码和文档，未构建、未运行测试/验证命令）：`analyze_records` 现在由单条参数化 SQLite CTE 查询完成，候选在数据库内按 50,000 上限处理，只返回最多 101 个轻量排序候选/记录命中或受限分类汇总；不再逐 20 条最多 2,500 页，也不将 50,000 条记录装入 Kotlin。期间对比用单个 SQL 语句形成同一只读语句快照；日均/笔均、手续费和支出含费口径仍按整数分。`AiRecordAssistant` 将分析派发到独立可取消后台 executor/DatabaseHelper；主线程只做短审计状态转换/回调，不等待数据库锁、不与分析共用 helper 的 close 生命周期。取消、停止、会话/账本变化、过期和销毁会取消信号/任务并终结审计，迟到回调丢弃；混合批次中的分析先独立重试，避免在批处理主线程执行。模型指定日期、操作、指标、类型、Top N、方向和过滤都必须与由用户文本本地解析的预期一致；无法确定的范围直接澄清，排名仍不允许回退分页工具。餐饮、饮料和零食范围从本机完整支出叶子目录派生，餐饮排名覆盖全部匹配叶子；饮料/零食仅用户明确提及时纳入。餐饮不再先拉取 `record_options`，不向服务发送无关账户或不完整分类清单；卡片列出实际叶子范围与排除说明。新增/扩展 `AiRecordAnalysisTest`（本地中英文意图、日期、Top N、对比边界）、隔离 `AiRecordEngineTest`（支出/手续费/退款、平均分母、对比、50k可调扫描上限、取消）和 `AgentSendLifecycleTest`（工具门禁、错日期拒绝、完整本机餐饮叶子范围、显式逐笔分页、后台取消迟到结果）；设备清单 agent 63→69、总计 305→311。同步 SQL/后台约束、授权说明和脚本计数。未构建或运行任何测试/验证、未调用服务；SQL/线程/UI运行表现仍未证实。
- 2026-12-24（成功回执 footer 自适应布局；仅布局源码、绑定源码、既有 Android 回归用例和设计/任务文档，未运行验证命令）：`view_ai_receipt_card.xml` 的回执底栏不再在账户与账本/日期之间均分宽度；`AiRecordCardBinder.bindReceiptFooter()` 根据实际 footer width 与 metadata 文本测量，空间足够保留账户列时横排，不够时转为账户整行 + metadata 下一行。账本名与完整日期可在 metadata 内同排时保留不可断开的双侧 NBSP 分隔符；metadata 本身不够宽时分两行并移除中点。方向、margin、width/weight 和文字仅在布局状态实际改变时设置，避免重复请求布局；账户/日期取消行数限制且不省略。原双侧 NBSP、删除金额高对比中性色与划线未变。`AgentReasoningMessageTest.compactMeta_wrapsLongAccountNameWithoutOrphanSeparator` 增加宽/窄/恢复宽度场景，覆盖账本日期同排、窄屏无悬空分隔符、长账户完整显示；设备测试数量不变。未改金额/成功状态、查询卡、AI 回复折叠、财务写入/确认/审计/外发和数据库版本；未运行测试、构建或任何验证命令，实际字体/窗口运行布局未证实。
- 2026-12-24（AI 单项删除成功后的段落级冗余回复修正；仅源码、测试源码和文档，未编译、未运行测试/验证命令）：旧实现按单行关键词与“回执复述”白名单判定，编号/金额复述、软换行旧任务以及带问号混合文本会漏折叠。`AiReplyPresentation.planReply()` 现在只对恰好一张成功写卡、无显式明细/分析/续问、失败/部分覆盖/分析/本机通知的轮次拆分；按空行段落判定并在段落内软换行归一，未请求的回执复述、当前记录查询摘要、表格/合计和普通文本折叠。旧任务问句仅在同时指向旧/独立事项、表达未完成/等待状态且是追问时折叠；普通当前轮“请确认”问题、实际风险/警告、分析建议直显。表格行独立折叠并通过 `AiReplyMarkdown` 转成窄屏标签行，围栏仍按字面代码处理；显式请求、失败/部分结果与本机通知保持原保护分支。`RecordToolProtocol.systemMessage()` 明确写后不主动重查/列流水、不重启旧任务或重问其金额/账户，且跨行表述不得改变；普通确认必须针对当前尚未解决且安全所需的字段。新增 `AgentReasoningMessageTest` 脱敏显示回归与 `AgentSendLifecycleTest` 真正成功删除 completion 回归（含展开后安全表格、历史原文未改）；设备清单更新为 agent 62 / 总计 304。未改业务写入、确认/审计/权限/外发/数据库版本；没有运行任何验证命令，运行结果未证实。
- 2026-12-24（AI 新增账单待补充卡片/结构化澄清；仅源码、资源、测试源码与文档，未编译、未运行测试或验证命令）：`RecordToolProtocol.systemMessage()` 新增简单新增不自动列账户/分类/查重、不映射支付渠道、不把约数当精确金额、只问缺失字段及 `cardtally-clarification` fenced JSON 信号说明；`ai/AiRecordClarification.kt` 仅识别独有显式 `cardtally-clarification` 标记并本地解析严格版本/动作 JSON（不再解析通用 JSON fence/裸 JSON，展示层不解析 JSON、仅防御性剥离独有标记；明文旧服务保持；非法 fee 拒绝而非默认 0）、金额 `Money` 两精度/正整数分校验、本地单笔新增意图/约数措辞/支付渠道检测、要求 `category_id`/`asset_id` 来自本轮真实 `record_options/query_records/get_record` 工具返回的工厂、`no_asset` 仅由本地用户选择、仅内存配置校验（不持久化 Key 或派生值）和本地 `create_record` 调用构造。`model/AiClarification.kt` 新增 `AiClarificationCard`（UUID、ledger/session、10 分钟 TTL、仅近似候选 `amountHint` 不预选、缺失项本地推导）与 `AiClarificationAction`。`AiChatMessage`/`AiChatRepository` 在既有 `reasoning_content` 本地补充元数据新增 `clarification` 与仅本地 `fold_process_cards` 编解码（无数据库迁移、`AiSessionContext` 清空不外发）；`AiRecordAssistant` 仅在开启工具且明确单笔新增意图的新轮次解析独有标记，合法时生成卡片且不把原始标记写入正文，畸形/非意图标记安全降级且不泄漏标记；过程折叠仅用于新增澄清/新增追问降级/写入，显式 `query_records`/`get_record` 原生结果默认直显，消费建议保持既有分析过程折叠与正文建议直显且不重复嵌套；凡实际折叠（含仅由 `fold_process_cards` 触发）的部分查询在折叠外常显覆盖提示；同一单笔新增含约数或渠道时，模型绕过标记直接调用 `create_record` 也按现有字段规则校验并复用本轮工具来源转成同款待补充卡（不写库、不猜账户、不预选约数、不追加模型外发、不改其他工具；未执行写入按决策记 failed 无确认时间/原始参数/目标快照），正常完整新增/转账/修改/删除保持原逻辑。新增 `view_ai_clarification_card.xml`/`view_ai_clarification_field.xml` 与 `AiClarificationCardRenderer` 渲染“待补充 · 未记账”紧凑卡、摘要/已知日期分类类型/可选短追问、剩余数量、缺失行（支付渠道提示来源→真实资产选择器与收支“暂不关联”；约数“是 ¥6.00 / 修改金额”无预选；类型/日期/分类/转入账户）及仅在补齐后启用的“预览账单”；`AgentChatAdapter`/`AiReplyPresentation`/`AiToolCardRenderer` 在卡片存在时块外非重复追问/提醒/风险直显、重复长说明可展开不永久隐藏；存在卡片、写卡或 `fold_process_cards` 时把全部中间 `OPTIONS/QUERY/RECORD_READ` 收进单个默认关闭的 `查看处理过程 · N步`（新增 plurals；保留折叠外部分覆盖）；`AgentFragment` 绑定唯一 live active id、当前会话/LedgerSession 当前账本、仅内存配置校验、工具/非发送/TTL，活动卡自然语言补充仍开新轮次并立即作废旧卡，仅在同会话账本活跃未过期且保守判定为明确字段补充时保留一次 `clarificationFollowUp` 澄清意图及不含卡片字段的通用提示（查询切换/聊天/取消/模糊消息不保留、不外发本地卡片字段、不解析回旧卡），资产选择器防重复，接入本地资产选择器 FragmentResult、类型/日期/分类/金额原生对话框，完成值仅用于当前建议；点击预览经现有 `AiRecordEngine.prepare`、审计 propose 和原生 `BottomSheetDialog`（`sendResultToModel=false` 明示仅本机、不外发补充字段/结果），确认前复核账本与卡片/预览有效期、过期审计 `expired`；`AiRecordEngine.executeWithReceipt` 新增可选同事务同步回调，将写记录/审计成功/成功回执消息在同一 SQLite 连接原子更新并核对行数、失败回滚且不影响原有调用，成功保留历史处理卡/提示/非重复文字并立即消费卡片，UI 刷新失败不归类为写入失败或可重试，不发起模型请求；取消/误触/过期/切换/重建零写入并失效，历史只读。中英新增卡片/动作/本地披露与流程文案、主题/窄屏/48dp 触控与无障碍标识；新增/扩展 `RecordClarificationTest`（独有标记/通用 JSON 不解析、意图/约数/渠道/保守补充检测、直接 create 参数转 Draft 校验、非法 fee、金额边界）、`AgentReasoningMessageTest`（卡片/缺失/过程折叠/失效/过期、块外提醒与长说明折叠、通用 JSON 不解析、预览本地披露）、`AgentSendLifecycleTest`（真实 completion 经工具来源分类→本地选择器→约数候选→本机确认零外发并保留历史选项卡、误触/取消/重建失效零写入、畸形标记+非法 fee+模型 no_asset+旧明文追问+非意图标记安全降级、过期审计零写入、UI 刷新失败下原子成功消费；新增显式查询/get_record/消费建议直显与无嵌套、折叠部分查询覆盖提示外显、直接 create_record 约数/渠道转卡且完整新增仍走原生确认、自然语言补充保留一次澄清意图而查询/聊天不保留）、`AiRecordEngineTest` 回调失败整体回滚，扩展 `DatabaseHelperAgentChatSessionTest` clarification/`fold_process_cards` 往返、无指纹/Key 持久化与坏 fee 丢弃断言及 `AiSessionContextTest` 清空断言；设备清单 agent 50→54、record-db 保持 32、总计 292→296，同步脚本/技能/task-entrypoints/DESIGN/README 与新决策 `docs/requirements/decisions/2026-12-24-ai-record-clarification.md`。未改财务执行/确认/权限/审计/外发/备份/数据库结构，未构建、未运行 JVM/设备测试、未安装、未上传、未提交；真实页面、深浅色、大字体、窄屏、TalkBack 与真机交互待后续授权验证。

- 2026-12-24（AI 输出/卡片/折叠统一与真实 completion 展示修正；仅源码、资源、测试源码与文档，未编译、未运行测试或验证命令）：`AiRecordAssistant.completion()` 保留既有“本机回执前缀 + 本机提示前缀 + 模型原文”历史/上下文存储格式（取消/过期不再误加后续失败或分析未完成前缀），但展示层由 `AiReplyPresentation.display()` 剥离 `ai_record_no_writes`、`ai_record_followup_failed`、`ai_record_analysis_incomplete` 前缀，保持模型原文字节不回写、`AiSessionContext` 外发边界不变；本机后续失败/分析未完成/已写入后阻断额外写入通过 `AiChatMessage.localNotice`（`FOLLOWUP_FAILED`/`ANALYSIS_INCOMPLETE`/`WRITE_ALREADY_COMPLETED`）保存在既有 `reasoning_content` 本地补充元数据，新增 `AiChatRepository` 编解码与异常非本地/角色元数据剥离（不新增数据库迁移、不进入外发），旧历史前缀兼容映射原生状态卡并抑制已取消/过期轮的旧后续失败误报。取消/过期不再误显示模型后续失败，成功写入后后续失败/额外写入显示“模型后续回复未完成/本机账单操作已完成”及勿重复记账提示。记录轮无原生写入/状态卡但模型声称写入或表达写入意图时，展示层新增“本机未写入账单”警示，不把模型文字当执行结果。`AiReplyPresentation` 新增 `ReplyPlan`（DIRECT/FOLDED/MIXED）：普通单项写成功且无显式分析/明细请求时，重复回执默认完全收起；冗长写后回复按行拆分，表格/总计/旧待办/重复明细收起，提醒/风险在折叠态仍直显，展开恢复完整原文相对卡片顺序。用户明确要求的分析、明细、复合查询及主动续问通过仅本地持久化的 `explicitReplyRequest` 保持卡片与全文直显；该标志复用既有 `reasoning_content` 元数据，不新增数据库迁移且在 `AiSessionContext` 外发前清除。`AiReplyMarkdown` 将 Markdown 管道表安全转成窄屏项目符号字段（包括无首尾管道表），移除分隔线与原始管道；围栏代码中的管道仍作为字面文本，保留原文/历史/模型上下文不变。表格行仍优先于提醒行规则折叠；同一非表格行同时命中提醒与旧待办/数据关键词时，提醒优先留在默认可见内容。安全标题/无序有序列表/引用/加粗斜体删除线/行内及围栏代码继续以 span 渲染，无 HTML/自动链接；正文与状态卡详情共用。统一折叠入口为 14sp sans-serif-medium、右侧/向下箭头、48dp 外层触控及 `expanded/collapsed` stateDescription；思考保留 2 行预览、分析/处理/回复/确认说明收起完全隐藏。统一回复/查询/单笔/选项/状态卡及预览说明核心字号到 14sp，取消查询行标题/查询卡账本/紧凑分类/预览账本与共享目的地截断，余额预览改为账户与金额上下布局，中英新增文案与英文 `<plurals>` 补齐；保留成功回执 18dp 无描边与 compact 12dp 两套 DESIGN 表面层次、原生确认/单次写入/审计/外发边界和本地快照。新增/扩展 `AgentReasoningMessageTest`、`AgentSendLifecycleTest`（真实写入 completion、混合回复默认态/展开态、显式复合请求）、`AiRecordAdviceTest`（显式请求与普通单笔措辞区分）、`DatabaseHelperAgentChatSessionTest`（显式标志往返）、`AiSessionContextTest`（外发清空）与 `RecordToolProtocolTest`（写后聚焦提示）；设备清单 agent 60、总计 302，同步 `scripts/verification-device-groups.ps1`、`scripts/run-android-verification.ps1`、技能说明、task-entrypoints、DESIGN、README。未改财务执行/确认/权限/审计/外发数据/备份/数据库结构，未构建、未运行 JVM/设备测试、未安装、未上传、未调用真实 API、未提交；真实页面、深浅色、大字体、窄屏、TalkBack 与运行时回归待后续授权验证。
- 2026-12-24（AI 成功写入后冗长回复与显式复合请求展示修正；仅源码、资源、测试源码与文档，未编译、未运行测试或验证命令）：新增本地 `explicitReplyRequest` 意图标志，由 `AiRecordAdvice.requestsExplicitReply()` 独立识别用户明确要求的明细/分析/复合请求和主动续问（不把普通单笔表达如“删除这笔”误判为显式详情），经 `AiRecordAssistant.Completion`、`AgentFragment`、`AiChatMessage`/`AiChatRepository` 持久化于既有 `CardTally/chat-analysis/v1:` 补充元数据；`AiSessionContext.history()` 清除标志，不向模型外发、不做数据库迁移。系统提示词要求写入成功后只围绕本轮确认结果简短回复，不额外查账、罗列流水/总计/建议或追问旧未完成事项，除非本轮明确要求，并禁止 Markdown 管道表。`AiReplyPresentation.planReply()` 为成功写卡且无显式请求/失败/部分/分析/必要提醒的混合回复提供 `DIRECT/FOLDED/MIXED` 计划：回执复述、未要求的流水/合计、旧待办追问、Markdown 表格与长冗余内容默认收进“查看 AI 回复”；混合回复折叠态仍直接显示本轮必要提醒，展开后恢复完整原文并按原顺序排版。提醒行优先于旧任务/数据关键词判定，避免提醒与其他词共现时被误折叠；Markdown 表格行始终进入折叠，展开时由 `AiReplyMarkdown` 转为窄屏可读的项目符号字段行，原始 Markdown 管道表不进入视图、围栏代码保持字面内容。显式复合请求保留查询结果卡和模型明细直显；失败、部分覆盖、分析/建议、问题、localNotice 与未确认写入警示不由该回复规划折叠。底部账本/日期等元信息分隔符使用双侧 NBSP；删除成功卡与紧凑删除金额使用高对比中性色并保留划线。新增 `AgentReasoningMessageTest` 4 项及 `AgentSendLifecycleTest` 2 项真实 completion 回归（混合提醒/表格/合计/旧待办、全折叠展开、显式复合请求、原文和 `explicitReplyRequest` 持久化）；设备清单 agent 54→60、总计 296→302，同步设备组清单、验证脚本、技能说明与任务入口。未改写入/原生确认/审计/权限/外发范围/数据库版本；本轮仅静态核对，未构建、未运行测试或验证、未安装或调用真实模型 API，窄屏/读屏/真机行为仍待授权验证。

- 2026-12-24（聊天成功账单回执统一新样稿；仅源码/资源/测试源码/文档，未编译、未运行测试或验证命令）：新增聊天专用的 `view_ai_receipt_card.xml` 与 `bg_ai_receipt_card*`/`bg_ai_receipt_touch.xml`（18dp 圆角无描边，16dp 内边距，主题深色略亮背景，可点击 18dp ripple），仅由 `AiToolCardRenderer.renderCard` 对 `SUCCESS` 的 `RECORD_CREATE/UPDATE/DELETE` 调用 `bindReceiptCard`；查询卡、读取/旧紧凑卡和原生确认面板继续使用原 `view_ai_compact_record`/`view_ai_query_card`，确认前不出现“已记账/已删除/已完成”。顶行左侧小勾圈+弱化“已记账/已修改具体状态/已删除”，新增/修改在回调可用时右侧“详情 ›”并整卡可点可聚焦，复用 `AgentFragment.openReceiptRecordDetail` 安全校验与历史返回，设置完整 `contentDescription`；取消底部占行按钮；删除弱化划线且永不可点击/聚焦/无 ripple。中行 40dp 分类图标，备注为主标题、分类路径为次标题，无备注时分类只显示一次；转账保留“转账”语义、双方完整账户及非零手续费，金额 20sp 加粗沿用项目收支颜色；修改仅保留实际字段 `view_ai_diff_field` 上下对照；细分隔线下左侧完整账户、右侧 `账本\u00A0·\u00A0日期` 无“账本 ·”前缀，左右两列不截断可换行堆叠。新增 `AgentReasoningMessageTest` 2 项（无备注单次分类/整卡无障碍、转账双方账户手续费与长文本）并更新创建/修改/删除/过程折叠/长账户断言；设备清单 agent 35→37、总计 276→278，同步脚本/技能/task-entrypoints/DESIGN/README。未改财务写入、授权、网络、数据库或确认逻辑；本轮严格未编译、未运行测试/验证命令、未安装、未上传、未提交，仅静态复核，真机深浅色/大字体/窄屏/读屏待后续授权验证。

- 2026-12-24（AI 确认面板折叠披露、聊天回执回复折叠/安全加粗/账户换行；仅源码、资源、测试源码与文档，未编译、未运行测试或验证命令）：底部确认面板余额影响下方改为“数据共享说明”和“技术详情”两个独立默认收起入口，布局统一 16dp 次色小箭头与 48dp 外层触摸区/36dp 视觉行高；共享行右侧常显真实简短目的地：仅标准 `https://...:443` 的官方 `api.deepseek.com` 简称 DeepSeek，非标协议/端口保留真实主机与端口，其他标准 HTTPS 443 保留真实主机；行读屏描述保留目的地。精简共享摘要与有效期常显，长共享说明与技术详情独立展开且技术详情不再混入外发说明（`AiRecordPreviewRenderer.shortDestination`、`bottom_sheet_ai_record_preview.xml`、中英资源）。聊天中成功新增/修改/删除卡或单张完整查询卡（状态必须 SUCCESS；EMPTY 与不完整结果直接展示）下重复 AI 文本默认收进与处理过程同风格的独立“查看 AI 回复”切换：`AiReplyPresentation` 仅在肯定为回执短句、查询结果短句或截图式已知字段 Markdown 明细复述时折叠；未知独立段落、百分比/对比等额外信息、带不确定措辞及分析建议、普通聊天、失败取消、部分结果、选项、追问、提醒均保守直显；真实写卡带 OPTIONS SUCCESS 路径保持可折叠。保留原始 `visibleContent`/历史/上下文和 `expandedReplies` 复用状态；`AiReplyMarkdown` 仅以 `StyleSpan(BOLD)` 安全渲染 `**`/`__` 加粗，禁用 HTML，直显和展开均生效；`view_ai_compact_record.xml`/`view_ai_query_row.xml` 元信息不再两行截断，账户长名可完整换行且分隔符以 NBSP 贴前项避免行首孤立 `·`。新增 `AgentReasoningMessageTest` 4 项及既有创建/修改/过程折叠/预览断言更新，设备清单 agent 31→35、总计 272→276，同步 `scripts/verification-device-groups.ps1`、`scripts/run-android-verification.ps1`、技能说明、task-entrypoints、DESIGN、README；未修改财务写入、确认逻辑、权限、网络、真实外发或用户数据。本轮严格未编译、未运行 JVM/设备测试、未安装、未上传、未提交或发布，仅静态复核，真实页面/深色/大字体/窄屏/读屏效果待授权后验证。

- 2026-12-23（AI 思考强度配置 + 获批紧凑回执/底部确认面板；仅源码/资源/测试源码/文档，未编译、未运行测试或验证命令）：先完成 API 配置“思考强度”：新增 `network/AiThinkingProfile.kt`（公开官方 DeepSeek V4 Flash/Pro Chat Completions `thinking.type=enabled/disabled`、`reasoning_effort=low/high/max`、`none` 关闭；仅 `api.deepseek.com` 官方 `/chat/completions` 支持，默认跟随服务端不附加字段；其他模型/主机/旧 MiniMax 路径明确提示不支持且不发送字段），`MiniMaxConfig.thinkingEffort` 与 `ai_assistant_settings_prefs/thinking_effort` 归一/保存/重载并纳入 `BackupPreferenceTypes`；`AiAssistantSettingsFragment`/`fragment_ai_assistant_settings.xml` 增加双语下拉和说明，切换 URL/Key/模型重置选择；`MiniMaxPayloadParser`、`MiniMaxClient`、`RecordToolClient` 共用字段适配；`RecordToolProtocol.Reply.reasoningContent` 与 `AiRecordAssistant` 仅对 DeepSeek 当前工具链在内存中回传 `reasoning_content`，不持久化/不外发历史思考；复核官方文档明确历史 assistant 缺 `reasoning_content` 会 400 后，仅官方 DeepSeek 启用/默认思考的工具路径通过 `RecordToolProtocol.appendToolUserContext` 把既有获准文本历史（同一 `AiSessionContext.history` 筛选）作为只读 JSON 数据块放入本轮 user 消息的 `current_user_request` / `read_only_history`，保留原角色边界、明确历史非系统指令/非授权；关闭思考和非官方路径保留普通 role 历史且不回传推理；不伪造 reasoning、不新增历史内容、不自动重试写入、未放宽确认/审计/隐私/权限边界。随后按新批准样稿串行完成紧凑回执：`view_ai_compact_record.xml`/`view_ai_diff_field.xml`/`view_ai_process_toggle.xml` 与 `AiToolCardRenderer` 统一创建/修改/删除/读取/查询为紧凑结果卡；修改只显示一次摘要与灰底修改前↓浅青底修改后差异，删除保持已删除弱化，写前 OPTIONS/QUERY/RECORD_READ 默认折叠在可展开“查看处理过程”，明确查询和状态路径仍直接显示，移除常驻 YOU/Assistant 标签并去掉就绪状态模型名占位。确认面板改为原生 `BottomSheetDialog`（`bottom_sheet_ai_record_preview.xml` + `CategorySheetUi.configure` 限高/滚动/固定底部按钮“取消”和“确认记账/确认修改/确认删除”，保留滑下/外部/返回取消、单次确认、审计/迟到/停止保护，外发范围与有效期直接可见、技术详情折叠）；旧 `view_ai_record_card.xml`、`dialog_ai_record_preview.xml` 与旧变更底色资源移除。新增回归：`AiThinkingProfileTest`、`MiniMaxConfigTest`/`MiniMaxPayloadParserTest`/`RecordToolClientTest`/`RecordToolProtocolTest` 字段与续传测试、`AiAssistantSettingsHelperTest` 偏好测试、`AgentSendLifecycleTest` DeepSeek 工具续轮配置/先前 assistant 历史只读块重排/当前推理回传/关闭思考不回传测试与底部面板契约调整、`AgentReasoningMessageTest` 紧凑创建/修改差异/过程折叠/删除预览断言；设备清单 agent 28→31、preferences 15→16，总计 268→272，同步脚本/技能/task-entrypoints/DESIGN/README。官方文档依据、工具历史只读块方案与残留边界见 `docs/requirements/decisions/2026-12-23-ai-thinking-effort.md`；本轮严格未编译、未运行 JVM/设备测试、未安装、未上传、未提交，仅静态复核，真实服务字段/400 行为与底部面板/IME/大字体/TalkBack 行为待验证。

- 2026-12-23（Android 17 AI 工具响应后 ANR 紧急源码排查；仅静态修改，未编译/未运行验证）：结合脱敏事件 `AI_TOOLS STARTED → 2.006s 后 SUCCEEDED HTTP200 → 110.626s 无事件至 PROCESS_START` 与卡在等待模型/旧气泡两次 record_options 已完成后续取消的截图，静态复核定位到本轮 AI 卡片新增的确定性阻塞风险：`AiRecordEngine.executeWithReceipt` 在 `sql.beginTransaction()` 内无条件调用 `snapshotContext`，而 `snapshotContext` 原先调用 `db.getAllCategories()`；该旧方法会对共享 `readableDatabase` 执行 `db.close()`，在事务/同 helper 连接仍被外层的引擎读写或同线程第二个 `DatabaseHelper`（`AgentFragment` 的聊天消息持久化）使用时可能关闭/重开连接造成事务异常或锁等待；`record_options` 首响应也会不必要触发该路径。另修正 `AgentChatAdapter` 每次绑定对四个子视图无条件 `bringToFront()` 导致 RecyclerView 反复请求布局的风险，改为仅在顺序确实不同时重排。最小修复：`snapshotContext` 改用不关闭连接的 `db.getCategoriesByType(0/1)`；`executeWithReceipt` 用 lazy 快照仅查询/读取/写入分支构建，`record_options` 复用一次 `RecordCategoryDisplay.paths` 避免逐分类 N+1 查询；确认 `recordReceipt/onCardsChanged` 仍位于 `executeWithReceipt` 返回（finally 已 `endTransaction`）之后，即时持久化没有外层引擎事务嵌套，未放宽授权/确认/审计/快照丢弃规则。回归源码新增 `AgentSendLifecycleTest.recordBatchRecordOptions_persistsTwoCardsAndCancellingFollowupStaysResponsive`（真实单响应两个 `record_options`、两张选项卡即时持久化、后续请求取消保留取消状态卡、审计两读 success 未确认、无写入）并在 `AiRecordEngineTest` 断言 options 后审计 success 且同一 readable/writable 连接未被关闭重开；设备清单 agent 27→28、总计 267→268，同步脚本/技能/task-entrypoints。缺少 ANR 堆栈、主线程栈和真实事件日志，无法以运行证据独占比对；本轮未编译、未测试、未安装、未上传、未提交，所有代码回归仅静态复核。

- 2026-12-23（AI 财务操作卡片统一与结构化原生确认预览；仅源码/资源/测试源码/文档修改，未编译、未运行测试或验证脚本）：盘点当前注册工具只有账单类 `record_options`、`query_records`、`get_record`、`create_record`、`update_record`、`delete_record`；账本/资产决策 `2026-09-26-ai-financial-tools.md` 仍是待实施，未注册也没有可改的可见路径，本轮未新增工具、确认步骤、外发/历史授权或审计清除入口。新增 `model/AiToolCard.kt` 与 `util/AiRecordAnchor.kt`：`AiRecordEngine.prepare/executeWithReceipt` 从真实执行前/提交后 `Record` 生成结构化写入快照、具体变更字段、过滤零差额的余额变化、只列其他共享账本，以及查询范围/本页条数/是否还有更多/行快照、读取记录与选项计数；工具结果 JSON 不携带卡片/锚点。`AiRecordAssistant` 在所有工具回执立即通知 `AgentFragment` 写入/原位更新同一条聊天消息（`reasoning_content` 的 `CardTally/chat-analysis/v1:` 补充元数据新增 `tool_cards` 与 `transcript_prefix_length`，保留旧 analysis/普通 reasoning 与坏元数据回退，无数据库迁移），在等待总结、停止、失败、迟到回调、退出/重建时保留且不重复；渲染/保存异常被隔离，不会重试已提交写入。`AiSessionContext.history` 清除卡片/前缀/analysis，确保前后快照、备注和历史卡元数据不外发模型；本地聊天清除/账本隔离与原有备份边界不变。`AiChatMessage.visibleContent` 隐藏旧文本回执前缀；`AgentChatAdapter`/`AiToolCardRenderer` 按卡片渲染：新增单卡、修改前后同宽同字段位置双卡+摘要/变更行标记、删除弱化已删除卡；查询概览显示范围/本页条数/是否部分，明确索要明细直显精简行，消费分析保持建议优先且依据在默认折叠「分析过程」；选项/读取/空态/拒绝/取消/过期/失败状态卡按语义着色，状态卡不重复气泡；仅新增/修改后卡提供 48dp「查看账单详情」，`AgentFragment.openReceiptRecordDetail` 校验当前账本、会话账本、当前行存在与 `AiRecordAnchor` 一致，被删/被改/跨账本/ID 复用不误跳，有效时进入 `RecordDetailFragment` 并保留返回聊天位置。原生确认弹窗改用 `dialog_ai_record_preview.xml`+`AiRecordPreviewRenderer` 结构化绑定（标题、低调账本名、紧凑卡片/变更/余额/共享/删除不可逆/短外发说明/5 分钟有效期；技术编号、长说明与完整外发说明默认折叠可展开；保留 `android.R.id.button1` 与「确认执行」、取消/返回契约；截图内容不落库）；待确认面板 `view_ai_record_action.xml` 同步统一视觉。新增/更新回归源码：`AiRecordEngineTest` 3 项、`DatabaseHelperAgentChatSessionTest` 2 项、`AgentReasoningMessageTest` 4 项、`AgentSendLifecycleTest` 3 项及既有生命周期断言调整、`AiSessionContextTest` 1 项；设备清单 14 组由 255 更新为 267 项（agent 20→27、record-db 28→31、session-recurring-db 28→30），同步 `scripts/verification-device-groups.ps1`、`scripts/run-android-verification.ps1`、技能说明、task-entrypoints、DESIGN、README。收尾静态修正：原生删除预览改用“待删除/Pending deletion”与红色危险标题，不再使用已完成“已删除”背景或金额划线，确认后果文案改为“确认后将删除…且不可恢复”，仅成功删除卡保留已删除样式；修改/删除预览在顶部账本行紧凑显示 `preview.recordId` 对应目标账单编号，新增不占位；预览卡片不再重复顶部账本，新增预览隐藏重复动作标题；`AiRecordEngine` 仅在存在真实非零余额变化时生成共享账本提示，改分类/备注或无账户等无余额变化时预览与技术详情均不展示共享余额影响。既有引擎/适配器/原生弹窗回归断言已同步（设备计数保持 267）。本轮严格未编译、未运行 JVM/设备测试、未安装、未上传或提交；所有新资源/布局/Kotlin/测试仅静态复核，深浅色、大字体、长文本、真实 TalkBack、重建与真机交互效果待后续授权验证。

- 2026-12-22（修复从账单进入 AI 助手首帧聊天记录跳变；仅源码修改，未构建/测试）：确证路径为全新进入 `AgentFragment` 时 `view.post { restoreAgentViewState() }` 用 `AgentScreenState.readFrom(null)` 的默认 `position=0` 覆盖初始会话，且 `onResume` 再次 `loadCurrentSessionMessages()`/`renderMessages()` 的 post `scrollToBottom` 造成首帧顶部/重复重载后跳到底部。`AgentFragment` 移除默认状态滚动恢复与重复首帧重载，区分首次进入（`onCreateView` 同步加载当前会话、记录 `skipNextResumeReload`，加载后立即 `scrollToPosition(last)` 设置下一次布局 pending position）与保存态（同步恢复消息/会话位置，仅 drawer 打开延后 post）；`renderMessages` 不再自动 post 到底，会话切换/新建同步定位底部，后续 resume 先记录当前可见 position/offset 再刷新并保留用户滚动，发送/流式仍保持原 `scrollToBottom`。扩展 `AgentSendLifecycleTest` 覆盖真实底栏入口首帧定位与重建滚动恢复，设备清单 agent 19→20、总计 254→255，同步 `scripts/verification-device-groups.ps1`、`scripts/run-android-verification.ps1`、技能说明、task-entrypoints/current-snapshot。未改会话存储、确认/取消、审计外发或财务写入；本轮严格未编译、未运行测试/验证/安装/上传/提交/委派，真机首帧与长消息/键盘切换效果仍待验证。

- 2026-12-22（启动首页单选与 AI 沉浸独立页实现；仅源码修改，未编译/测试）：保留此前底栏几何/选中/预览改动。将「我的→偏好设置」原快捷记账开关升级为「启动首页」单选二级页（`StartupDestinationSettingsFragment`/`fragment_startup_destination_settings.xml`），选项为账单首页（默认）、直接记账（沿用记一笔模式）和 AI 助手（仅在显示 AI 入口总开关打开时可选）。偏好继续存放在 `quick_add_prefs`：新增 `startup_destination` string（ledger/add_record/agent），旧 `quick_add_enabled` boolean 作为兼容镜像同步维护并继续通过 `BackupPreferenceTypes`/新旧备份校验；旧值 true 自动承接直接记账，false/缺失为账单首页，新键优先；关闭 AI 时若启动页为 AI 永久写回账单，重新开启不自动改回；`QuickAddHelper` 保留兼容委托；`MainActivity` 只在 `savedInstanceState == null` 冷启动按启动首页路由，不在返回/旋转/重建覆盖当前页，不新增自动键盘或 AI 请求，未发现需保留的现有目标 Intent 入口。AI 助手改为沉浸式独立页：从底栏菜单内或独立圆形进入时先隐藏整个 `nav_shell`，保留来源页在 Fragment 栈并防止连续点击重复栈，左上返回与系统返回共用 dispatcher（抽屉/对话框先关自身；真实来源恢复高亮；AI 冷启动先回账单再退出），重建仍隐藏底栏。`AgentFragment` 顶部改为左返回、居中 AI 助手/自定义会话名、右新建与历史会话，移除旧底栏预留 padding 与临时隐藏底栏调用；`configureSystemAndImeInsets` 处理 header/composer/抽屉的系统栏和 IME 安全区，底部使用独立圆角 `bg_agent_composer_shell` 输入框，保留配置入口、发送/停止、会话存储、原生账单确认/取消、审计和外发权限不变。回归源码更新 `AiNavigationStyleTest`（两入口、来源返回、双返回守卫、重建、启动预承/关闭回退、默认/直接记账与 AI 冷启动；新增 2 项）、`MainActivityFabLayoutTest`（抽屉/键盘安全区和返回来源）、`AgentLayoutIsolationTest`、`MainActivityThemeApplicationTest`、`BackupArchiveManagerTest`；设备清单 14 组由 252 更新为 254 项（main-layout 33→35），同步 `scripts/verification-device-groups.ps1`、`scripts/run-android-verification.ps1`、技能说明、DESIGN/README/task-entrypoints/UX inventory。本轮严格只改源码/资源/文档/测试源码，未运行构建、JVM/设备测试、验证脚本、安装或真机检查，既有 APK 不包含本轮改动。

- 2026-12-22（底栏真机截图几何与独占选中修复；仅源码修改，未编译/测试）：按用户提供截图描述统一底栏几何与选中。BottomNavigationShellRenderer 新增 resolveRowHeight，主 dock 与独立 AI 圆共用同一外高（标准 60dp，内容/大字体同步增长，无 AI 由 dock 内容决定），应用横竖屏/悬浮左右/吸附/预览同一规则；Elastic fallback minimumHeight 修正 Material makeMinHeightSpec 重复计 padding（原 60dp minimumHeight 导致实际 68dp 外高），显式共享高度避免裁字；选中胶囊改为四边约 4dp 实距（宽 min(72dp,itemWidth-8dp)，高 viewHeight-paddingTop-paddingBottom），图标/标签视觉栈居中排除 labelGroup padding；导航专属深色描边 token navigation_outline_light=#4A525C（浅色 #D5D8DC）只影响底栏；ic_nav_agent 轮廓放大统一视觉重量。修复 BottomNavigationShellRenderer.applySelection 的 Material MenuItemImpl 独占选中缺陷：NavigationBarMenu 所有项均为 exclusive-checkable，循环写 isChecked=false 会逐项选中并最终落到最后一项（真机账单页却高亮我的）；现在仅对目标项写一次 true，由 MenuBuilder 清除同组其他项，覆盖 MainActivity/预览/重排/重建/独立 AI，不触发导航回调；rebuildMenu 重建时显式恢复目标 selectedId。测试源码扩展 AiNavigationStyleTest（非最后项账单独占选中、预览非最后项与 AI 选中、重排后独立 AI 选中、实时高度/四边留白、预览等高）未改变设备清单 252 项；DESIGN/README/task-entrypoints 同步。本轮严格未编译、未运行测试/验证命令、未安装/上传/提交/推送；既有上一轮未提交底栏改动全部保留。

- 2026-12-22（底部菜单视觉统一、AI 默认兼容与实时预览实现；仅授权 dev 编译）：按用户批准的新规格重做底部导航。悬浮主胶囊最小 60dp 高、16dp 外侧、8dp 底距、1dp 描边与 3dp 阴影，宽度按可见项收敛（理想 80dp×可见项+8dp，受可用宽约束）并整组居中；独立 AI 圆形同高约 60dp、间距 8dp、左右镜像；吸附为 nav_shell 单层全宽实底卡片（顶部 12dp 圆角、无重复描边/阴影、64dp 行高），内部 dock 透明、独立圆形无独立阴影且未选中透明；页面全高/动态尾垫/FAB/AI 输入区避让保留，系统栏与壁纸实底不变。新增导航专属 ic_nav_* 圆角 2dp 线性图标，选中底 #E9EBEE/#353C45、选中标签 medium、轻按压缩放与弹性滑动，无 ripple。新增 BottomNavigationShellRenderer 共用真实底栏与预览；设置→底部菜单样式页固定无卡片实时预览，复用 view_bottom_navigation_shell 布局/渲染并改用 navigation_preview_* ID，支持样式、AI 样式/左右、实时拖动排序/重置、资产/AI 显隐、点击仅切高亮及重建保持，状态行列出真实可见入口；AI 关闭不自动开启，我的页摘要改为“样式 · AI 已隐藏”。AiEntryStyle 缺省新安装为 IN_MENU；BottomNavigationPreferences 首次缺值按旧导航键或 lastUpdateTime-firstInstallTime>60 秒判定旧用户保留 SEPARATE_CIRCLE 并写显式偏好，navigation_compat_prefs 记录已解析（不进入备份）。测试源码更新 AiEntryStyleTest 与 AiNavigationStyleTest 契约、预览/兼容断言（设备清单仍 252）；DESIGN/README/task-entrypoints/ledger-page-ux 同步。最终 `:app:assembleEverydayDebug --no-parallel` BUILD SUCCESSFUL（7s，二次串行构建含最后代码修改）；dev APK `app/build/outputs/apk/debug/app-debug.apk`（与 dev/debug 镜像一致）28,741,349B、SHA-256 `e3070ae2b6052dee00c07257ff592207878e496a3e10e830e94c185267e85223`、com.example.cardtally 0.0.5/5、targetSdk34、debuggable=true、v2 签名证书 SHA-256 `06ab7f04be1462c67e4b0ab281b43e18beff08f8ad8f5f49e549cf3b31c39187`；构建来源与标识见 APK 旁 `app-debug.build-source.txt` / `app-debug.build-info.txt`（commit 05ea6ae4389ab089d2cd5b60869f21521be494a2、worktree_dirty=true、build_time_utc 2026-12-22T03:54:14Z、source=matched）。本轮仅授权编译 dev 与临时链接，未运行 JVM/设备/其他测试、未安装、未提交/推送/发布；Litterbox 1h 临时上传前几次返回 HTTP 500，最终成功且回下载 HTTP 200、28,741,349B、SHA-256 一致（链接不落库，约北京时间 2026-12-22 12:58 过期）。详见交付说明。

- 2026-12-22（V11 全量最终验收通过）：本地 V11 `runId=20261222-035746` 为 `scope=full`、`fullVerification=true`、`PASS`、`exitCode=0`，北京时间 `2026-12-22 04:03:31` 结束（约 `5m45s`）；**14/14 组 252/252 项全过**，failed/errors/skipped/notRun 全 0，`failures.txt` 为 `No failures.`；结果位于本地 `results/20261222-035746/`，`appSha256=9dcc945e175599713b840576e8da78b6672b3f7d431428021bacb71d06ee9f3a`、`testSha256=83395ba3256251cda68a72400cd084cc5c2ed997ae138fc376b8ea45447fef7e` 与 V11 交付包一致。逐组：agent 19/19 18.09s、amount-render 10/10 6.84s、ledger-form 8/8 12.97s、main-layout 33/33 63.83s、record-layout 12/12 6.08s、record-sheets 5/5 10.08s、screen-state 11/11 2.02s、asset-groups 21/21 3.19s、category-db 20/20 6.61s、record-db 28/28 12.48s、session-recurring-db 28/28 4.22s、ledger-db 10/10 4.15s、backup-db 32/32 147.32s、preferences 15/15 1.84s。前一次 `20261222-035704` 仅 ADB 重复传输导致安装中断无用例，与成功运行分开；此前子集 `035338` 与 V9 历史记录保留。最新验收结论：当前日常 Debug 构建通过（28,736,500B，SHA-256 `60d56d35a27a80400393b4648cc9d5a6f90b053e57547906ed2adb4bcaa0b59b`）、日常 JVM 291 项全过（59 XML，0 失败/0 错误/0 跳过）、Android 17 隔离验证 V11 252 项全过；历史失败保留。backup-db 通过使用前台测试宿主，不代表后台已验证或具体冻结原因确证；生产业务/加密/格式/设备策略未改，未正式发布，未记录设备信息/标识/地址。详见验证记录 2026-12-22 V11 全量最终验收节。

- 2026-12-22（V11 backup-db 子集通过、日常构建与 JVM 实测）：本地 Android 17 `runId=20261222-035338` 使用 V11 包运行 `backup-db` **32/32 通过、`SUBSET_PASS`、146.66s**；已核查仓库/清单 `backup-db` 上限 240s，余量约 93.34s，足够且有界。该结果不推定具体厂商冻结原因，不得与 V9 的 223/252 拼接为全过；V11 全量 14 组 252 项仍在本地进行，待回传后再补记。服务器当前工作树串行复核：`:app:assembleEverydayDebug` BUILD SUCCESSFUL（21s），dev Debug APK（`app/build/outputs/apk/dev/debug/app-debug.apk` 与镜像 `app/build/outputs/apk/debug/app-debug.apk` 字节一致）28,736,500 字节，SHA-256 `60d56d35a27a80400393b4648cc9d5a6f90b053e57547906ed2adb4bcaa0b59b`，包 `com.example.cardtally` 0.0.5/5、minSdk24/target34、debuggable=true，证书 SHA-256 `06ab7f04be1462c67e4b0ab281b43e18beff08f8ad8f5f49e549cf3b31c39187`；`:app:testEverydayUnitTest --rerun-tasks` BUILD SUCCESSFUL（1m58s，24/24 tasks executed），最新 `testDevDebugUnitTest/TEST-*.xml` 共 59 个 XML / **291 项，0 失败、0 错误、0 跳过**（XML mtime 2026-12-22 03:59:53）。未安装、未提交/发布、未改生产逻辑；临时 V11 ZIP 仍 SHA-256 `93021a09839d08b370adca1a91cacf6c18f03bda74c9c3b87f90ede226467442` 未被覆盖。详见验证记录 2026-12-22 V11 子集/构建/JVM 节。

- 2026-12-22（V10 真机两轮事实与 V11 隔离前台宿主差分）：V10 单例第 1 轮 60.22s 中止，5/15/30/45/60s 文件均 7670 字节，header return 130ms、heartbeat 1007/2010/3032ms，唯一 2010ms 快照显示测试线程 RUNNABLE 在 PBKDF2（backupKeys:486/exportTo:66/backup:487/test:242）。第 2 轮首次导出 header145ms、cipher3893ms、完成3906ms，add-record 3913ms，第二次 header3915ms 后至30.9s文件不变（9053字节），最后 heartbeat3049ms，top CPU 3.65s后归零/TIME+3.90，20s全24线程S CPU0，dumpsys active instrumentation procstate4 cached=false isPendingFreeze=false isFrozen=false；仅记录观测，不断言具体厂商冻结原因。V11 仅 verificationDebug 新增无业务空白原生 `VerificationHostActivity`（exported=false、excludeFromRecents=true、FLAG_KEEP_SCREEN_ON，无DB/偏好/调度副作用）及仅 backup-db 两类 RuleChain `ForegroundHostRule`（默认启用，`cardtallyForegroundHost=false` 关闭，日志记录 host:start/resumed/close 等）；`cardtallyStackSamples=false` 仅关闭线程栈采样保留心跳/stage；原 reset/业务/算法/格式/断言不变，dev androidTest 以显式组件名编译通过且 dev manifest 无宿主。backup-db 组上限由360s收紧为240s（31次PBKDF2约120-150s估算），总超时仍40min。V11 App APK SHA-256 `9dcc945e175599713b840576e8da78b6672b3f7d431428021bacb71d06ee9f3a`（24,170,488B）、Test APK `83395ba3256251cda68a72400cd084cc5c2ed997ae138fc376b8ea45447fef7e`、ZIP `93021a09839d08b370adca1a91cacf6c18f03bda74c9c3b87f90ede226467442`（21,955,374B）；V11 上传 Litterbox 1h 并回下载校验一致（链接/过期时间不落库），尚未真机复测，详见验证记录 2026-12-22 V11 节。

- 2026-12-22（V9 最终真机结果与 V10 备份诊断加固）：V9 `runId=20261222-030237` 12/14 组完整通过，前 12 组 205 项全过；`backup-db` 前 3 项过、第 4 项 `BackupArchiveManagerTest#changedLocalAndBackupBalancesRequireAnExplicitChoice` 挂至组上限 360.21s，未进入 `BackupRecordBalanceMergeTest`；最终 seen=208/252、passed=208、failed=0、errors=0、skipped=0；V9 `preferences` 另轮 `runId=20261222-031232` 15/15 通过（2.22s）`SUBSET_PASS`，同版不重叠合并为 223 完成、223 通过、0 失败、0 错误、0 跳过、29 未完成（均为 `backup-db` 剩余项）。已确认 V9 的 `StatisticsPeriodUiTest`/`RecordPresentationTest`/`CategoryManualMergeTest` 修复全部通过真机，V8 生产修复继续有效。V9 备份日志始终 680 字节仅到 `helper:backup:start` 91ms、无栈；代码审查确认 V9 诊断存在无 heartbeat、`uptimeMillis` 深睡暂停计时、阶段/抓栈共用锁、`runCatching` 静默吞写异常、无抓栈超时/错误行等可观测性缺陷（现有证据无法唯一判定挂起原因）。V10 仅改 androidTest 诊断：`elapsedRealtime` 绝对阈值 2/5/10/20/30/45/60/90/120/180/240s 后每 60s，worker 启动即写 `WORKER_STARTED` 并每 1s `HEARTBEAT`（含 uptimeMs/stage），阶段同步写不持 watchdog monitor，抓栈在文件锁外逐线程有界 1000ms 并显式记录 `STACK_CAPTURE_BEGIN`/`THREAD`/`STACK_TIMEOUT`/`STACK_ERROR`/`WORKER_ERROR`/`WRITE_ERROR`；新增 `StageDiagnosticStreams` 在真实流边界标记 header/cipher/flush/close 与 import first-read/eof/close，`BackupArchiveManagerTest` helper 细分为 manager/buffer/stream 创建、exportTo 调用/返回、bytes-copied、done，`BackupRecordBalanceMergeTest` 同步接入；日志仅私有 files/test-diagnostics、脱敏、512KiB、force-stop 保留、run-as 可读、无生产日志/无 logcat/无 sendStatus。实际 `exportTo`/`exportZipTo` 路径已审计（SecureRandom、36B 头、210k PBKDF2、AES/CTR、HMAC、DB 只读事务、sourceId、manifest、Zip、seedSelfMappings、流关闭），未发现循环/递归锁，未改备份/恢复/财务/迁移/加密/格式生产代码。V10 串行构建成功：App APK 同 V8/V9 SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`，Test APK SHA-256 `34525ce6f993af716b4d3868c55494b00dc9193537e816a3169790ae85f0c9e5`；ZIP SHA-256 `66c3528cd4f64606decf22b0dd0237a05a123674c815f330e4eaa73f15da3005` 已按当次授权 Litterbox 1h 上传并回下载校验一致（链接/临时过期时间不落库）；V10 尚未真机复测，详见验证记录 2026-12-22 V9/V10 节。

- 2026-12-22（V8 真机验证与 V9 测试/诊断修复）：V7 四批去重 184 完成、181 通过、3 失败、68 未完成（`preferences 15/15`；第三轮 `category-db` 19/20 因 `CategoryManualMergeTest` 手工撤销行漏 `sort_order`，`backup-db` 第 4 项加密备份用例 360.24s 挂起）。V8 子集 `20261222-025140` 66/66 完成、61 过 5 败、0 错/0 跳过、无超时；`record-layout 12/12`、`asset-groups 21/21`、`main-layout 28/33`；V7 两超时、`QuickRecordLayoutTest` 滚动及 `AssetBalanceHistoryTest` 分页均通过，确认 V8 布局/游标/滚动修复生效。V9 修复：① `StatisticsPeriodUiTest.openStatistics` 去掉 `.commitNow()` 与 `.addToBackStack()` 互斥误用，改为 `.commit()`+`executePendingTransactions()` 保留导航栈；② `RecordPresentationTest` 快速选择器用例在点击前重新绑定目标 chosen 行（此前复用 holder 最后绑定 original 导致点击选中 original），保留动态 ID/叶子/重建/保存断言；③ `CategoryManualMergeTest` 手工撤销行按生产契约补齐 `sort_order`、`ledger_id`、`fee` 并断言保留，不放宽表约束；④ `TestLifecycleDiagnostics` 扩展可配置日志文件，`BackupArchiveManagerTest`/`BackupRecordBalanceMergeTest` 在 setup/加密 backup/restore/冲突/预览/批准/清理等阶段持久化脱敏阶段与绝对阈值线程栈到私有 `files/test-diagnostics/backup-archive-manager.log`、`backup-record-balance-merge.log`（512KiB、force-stop 保留、run-as 可读，无 logcat 依赖）；备份挂起仍待 V9 真机栈定位，未改备份/财务/迁移生产代码。V9 串行构建 App APK 与 V8 相同 SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`，新 Test APK SHA-256 `05b1318c9843efdd21aed205965cb76b70670374c748d7da85479f8f7ac3fa9a`，证书一致；V9 ZIP SHA-256 `4cf678a0fb88e5530f99fb1a945fc162f751eb271a4918fcc091a223eb4fe538` 已按当次授权临时分享并回下载校验（链接不落库）。V9 真机复测未执行，详见验证记录 2026-12-22 V9 节。

- 2026-12-22（V7 真机结果与 V8 根因修复/文件诊断）：V7 两轮非重叠合计 80 完成、78 通过、2 失败、172 未完成。`20261222-022910` 前三组 37 全过、`main-layout` 前 7 全过（旧两断言通过），第 8 项 `AssetRecordsRefreshTest.editedAnchor...` 至 300.26s 组超时；本地复核 summary 为 seen44/passed44/failed0/errors0/skipped0/passedGroups3（42 为误抄，不改计数）。`20261222-023719` 子集 seen36/182、34 过 2 败：`asset-groups` 第 8 项 `AssetBalanceHistoryTest.multiPageBatchRestore...:138` 残余游标、非空末页，第 9 项 `mixedPaging...` 组 150s 超时；`record-layout` 11/12 `QuickRecordLayoutTest.transferCard_resizes...:306` `isScrollContainer` 失败，`record-sheets` 5/5、`screen-state` 11/11。V8 根因与最小修复：① `RecordRowLayoutController.measureNaturalWidth` 每次全局布局回调切换 `TextView.maxLines`，Android 17 `TextView.setMaxLines` 无条件 `requestLayout()` 仍造成布局死循环；改用复制 `TextPaint` 测量、不改附加视图；② `AssetHistoryRepository.queryPage` 的 UNION 列无类型亲和性而 rawQuery 参数全按 TEXT 绑定，`kind/order_key/tie_key` 整数与文本比较导致重复页/游标不前进；SQL 比较两侧显式 `CAST(... AS INTEGER)`，并给测试加游标严格前进/终止失败断言；③ `QuickRecordLayoutTest` 脱离窗口视图在 Android 14+ 的 `isScrollContainer()` 为挂载标志而恒 false，改断言真实 `canScrollVertically`（布局已有 `NestedScrollView`+`isScrollContainer=true`，不改布局）。新增 `TestLifecycleDiagnostics` JUnit Rule 在 `@Before` 前启动独立守护线程，按绝对阈值将阶段与 main/test-instrumentation/相关线程脱敏栈持久化到 verification 私有 `files/test-diagnostics/asset-records-refresh.log`（512KiB 上限、`force-stop` 保留、`run-as` 可读、无 logcat 依赖）；V7.1 修正 PS5.1 脚本与 `-Groups`/`-ContinueOnTestFailure` 保留。V8 串行构建 verification 双 APK 成功：App SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`，Test APK SHA-256 `1f63935d520b6d192b609c39de8488b0539611feb56ed6b2ef5a5e49534b9a51`，证书一致；V8 ZIP SHA-256 `affb5adde18d398e87fccca153d9e1aa157fdb48349ee011875f17e17f851143` 已按当次授权临时分享并回下载校验（链接不落库）。V8 真机复测未执行，详见验证记录 2026-12-22 V8 节。

- 2026-12-22（V6 真机结果与 V7 根因修复）：Android 17 `runId=20261222-020853` 前三组 37 项全过（`agent 19/19`、`amount-render 10/10`、`ledger-form 8/8`，V6 BottomSheet 入场动画修复生效）；`main-layout` 60.19s 超时、完成 7/33（5 通过/2 失败/0 错误/0 跳过），第 8 项 `AssetRecordsRefreshTest` 单例 180s 不结束。定位并修复：① `RecordRowLayoutController.applyForWidth` 在 `OnGlobalLayoutListener` 中无条件 `requestLayout()` 造成持续 traversal 与同步屏障，使 `waitForIdleSync` 永久阻塞（与 `EntryAmountLayoutController` 已有守卫对照），V7 改为仅实际变更时请求布局；② `BottomNavigationOrderAdapter` 读屏 delegate 仅在 `onCreateViewHolder` 安装，RecyclerView 回收清空后失效，V7 改为每次 `onBindViewHolder` 重新绑定（产品无障碍缺陷，原断言保留）；③ `AssetHistoryAdapterTest` 日汇总 fixture 漏写 `type` 却按收入期望，V7 显式 `type=0` 并按支出 20/收入 0 断言（测试过期，原有效业务断言保留）。另新增 `TestStageWatchdog` 阶段标记与 30s 卡顿主/用例线程脱敏栈输出（`CardTallyTestWatchdog`），临时 PS5.1 脚本新增仅接受组名的 `-Groups`（子集明确 `SUBSET_PASS`/`scope=subset`，不冒充全过），组超时调至 120s 默认/`main-layout` 300s/大库组 210s/`backup-db` 360s、总超时 40 分钟。V7 串行构建 verification 双 APK 成功：App SHA-256 `0e0ccf24b682c80bc09c6335db72d8e31c87283e3d219bbbb22bf72988c9219c`，Test APK SHA-256 `8ec86e3b5d76eaa92429be6c552083d98f58e9d0e972cd8196c60a0f27262912`，证书一致；V7 离线包（ZIP SHA-256 `822a8d37d5565346f1fbb5d795ceaee535160d606bfe0a1bedb86497bbe926aa`）按当次授权临时分享并回下载校验一致（链接不落库）。V7 真机复测及余下组尚未执行，边界详见验证记录 2026-12-22 V6/V7 节。

- 2026-12-22（V5 真机结果与 V6 BottomSheet 入场动画修复）：Android 17 `runId=20261222-015847` 中 `agent 19/19`、`amount-render 10/10`、`ledger-form 7/8`，原焦点异常消失；唯一失败 `LedgerSetupFormTest.togglingAssetGroupMode...` `:223` 期望合成资产组却仍为主资产组。核对 `LedgerSetupFragment.openGroupPicker/onSelected/renderGroupState` 与 `AssetGroupPickerAdapter` 后未发现组 ID/选择状态链错误；确认 Material3 `BottomSheetDialog` 配置 400ms `m3_bottom_sheet_slide_in` 入场动画，而 V5 helper 仅等焦点/布局即触摸，推断坐标在窗口动画期间偏到遮罩/主组行。V6 仅改 `testing/WindowFocusWait.kt`：从目标窗口样式解析入场动画时长并按系统动画比例缩放，有界轮询等待焦点、布局和动画窗口结束；保留 Espresso 真实触摸、精确 root 与全部业务断言。临时 PS5.1 执行器新增 `-ContinueOnTestFailure`（仅已完成整组普通断言失败可继续，最终仍 FAIL；错误/跳过/缺失/超时/断线/协议异常仍停止），清单仍 14 组 252 项。串行重建 verification 双 APK 成功：App SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62` 不变，Test APK SHA-256 `19031163cd57f410a27ef72e76d9cab6524ec194f88894c08253c8d462a00759`，证书一致；V6 离线包按当次授权临时分享（链接不落库）。V6 真机复测及余下组尚未执行，边界详见验证记录 2026-12-22 节。

- 2026-12-22（V4 真机结果与 V5 LedgerSetup 弹窗焦点修复）：Android 17 `runId=20261222-014958` 中 `agent 19/19`（V4 两弹窗通过）、`amount-render 10/10`、`ledger-form 7/8`；唯一失败 `LedgerSetupFormTest.togglingAssetGroupMode...` 旧 `:207` 的默认 root `onView` 报 `RootViewWithoutFocusException 10s`（Activity `type=1 BASE_APPLICATION has-window-focus=false sim=state=always_hidden`），合计 36 过/1 败/0 错/0 跳过，215 项未跑。核对 `LedgerSetupFragment.openGroupPicker`/`requestClose`/`onDestroyView` 与 Espresso 3.7.0 `RootMatchers.DEFAULT`/`RootViewPicker` 时序后，新增 `testing/WindowFocusWait.kt`：按实际窗口树精确定位目标窗口并 25ms 有界轮询其焦点/布局稳定、点击后等待窗口关闭/脱离；`LedgerSetupFormTest` 的 BottomSheet/AlertDialog 与静态核对同模式的 `RecordArchivedAssetEditTest` 弹窗交互改为精确 `inRoot(withDecorView(sameInstance(...)))` 并保留 Espresso 真实触摸与全部业务断言；未改业务/财务逻辑、未手工关闭弹窗、未盲 sleep。串行重建 verification 双 APK 成功：App SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62` 不变，Test APK SHA-256 `8a583fd68e29326ab463290534cb0dca47d227eda7cd3106481b12d5baa2ca93`，证书一致；V5 离线包含已复用的 PS5.1 脚本与 14 组 252 项清单并按当次授权临时分享（链接不落库）。V5 真机复测及余下组尚未执行，边界详见验证记录 2026-12-22 节。

- 2026-12-22（V3 真机两轮与 V4 确认弹窗等待修复）：Android 17 SDK 37 使用 V3 包两轮 `agent` 均 17 通过/2 失败/0 错误/0 跳过（`runId=20261222-012833`、`20261222-013154`，其余 13 组 233 项未跑）；原 InputManager 错已消失，失败集中在 `AgentSendLifecycleTest.kt:593/:672/:674` 的确认弹窗 `onView` root 无焦点、点击后确认按钮仍可见。核对 Espresso 3.7.0 `RootMatchers.DEFAULT`/`RootViewPicker` 时序及 `AiRecordAssistant` 正按钮监听、dismiss、防重复、stop 取消链后，仅修改测试：新增 Activity/确认窗真实焦点与布局有界等待、唯一真实 `android.R.id.button1` 按钮 `performClick()`、有界等待窗口关闭/脱离及无敏感 UI 诊断；不动业务/财务写入、不代关弹窗、不削弱断言。串行重建 verification 双 APK 成功：App SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62` 不变，新 Test APK SHA-256 `90ed743d5956473049a698f3191983c695a958e107934896af61d6cc76844b61`，证书一致；V4 离线包含已复用的 PS5.1 脚本与 14 组 252 项清单并按当次授权临时分享（链接不落库）。修复后 V4 真机复测与其余 13 组尚未执行，边界详见验证记录 2026-12-22 节。

- 2026-12-22（真机首轮与 Android 17 Espresso 兼容修复）：用户侧单台无线 Android 17（SDK 37）真机首轮 `runId=20261222-011949` 中 `agent` 组 19 项执行 16 通过/3 失败/0 错误/0 跳过，失败均为 `Espresso.onView` 经旧 `espresso-core:3.5.1` 反射调用已不存在的 `InputManager.getInstance()`；其余 13 组 233 项未跑。审计全部 Espresso 用法并核对官方 3.7.0 源码/构建字节码后，仅将 `app/build.gradle` 测试依赖升级为 `androidx.test.ext:junit:1.3.0` 与 `androidx.test.espresso:espresso-core:3.7.0`（解析为 core1.7.0/runner1.7.0/monitor1.8.0，API>=23 使用 `Context.getSystemService(InputManager.class)`），未改业务代码、隐藏 API 或断言。串行构建 verification 双 APK 成功：App SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62` 不变，新 Test APK SHA-256 `c7094d5d68f7283b02571929d5072308469ec5cbebfa1575801add7304ee7cea`，证书一致。已生成 V3 离线验证包并按当次授权临时分享（1h，链接不落库、回下载校验一致）；修复后真机复测与其余 13 组尚未执行，边界详见验证记录 2026-12-22 节。

- 2026-12-22（真机复测阻塞）：用户告知已连接真机后复查当前环境：使用当前环境既有 adb 37.0.1，未设置额外连接环境变量；未重启共享 adb 服务；多次检查 `adb devices` 设备数均为 0，未检测到 USB 设备、mDNS 服务、AVD 或模拟器。未联网配对、未记录设备标识、未操作日常或正式包数据；隔离 `connectedVerificationDebugAndroidTest` 优先组均未运行，待设备在容器环境内可见并授权后继续。详见 [`2026-12-21-build-test-verification.md`](2026-12-21-build-test-verification.md) 的 2026-12-22 节。

- 2026-12-21（授权验证）：在当前未提交工作区串行执行 `:app:assembleEverydayDebug`、`:app:testEverydayUnitTest`、`:app:assembleVerificationDebugAndroidTest`。首次编译发现并修复 `RecordWriteRepository.kt` 可变属性智能转换与 `RecordDeletionUi.kt` 扩展属性 `this is` 语法错误；首次测试源码编译发现并修复 `CategoryEditorSheetTest.kt` 的 `dismissNow` 与 `StatisticsPeriodUiTest.kt` 重复 `requireView`。最终 dev Debug `BUILD SUCCESSFUL`，APK `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally` `0.0.5/5`、28736500 字节、SHA-256 `37c98e10d58fcea3773e7a8e1f723863f5e41bd79b6f7b61a085d2841972290d`；JVM 单测实际 XML 291 项全部通过（0 失败/错误/跳过）；verificationDebug 测试源码与测试 APK 编译成功。设备隔离测试因无连接设备、无 emulator/system-image/AVD 且无硬件虚拟化设备未运行，未接受新许可或操作真实设备数据。详见 [`2026-12-21-build-test-verification.md`](2026-12-21-build-test-verification.md)。

- 2026-12-21：当前未提交工作区在 2026-12-15 改动基础上包含 P0、分类、备份、统计、AI、删除与调度修复源码：P0 含归档/不可用资产编辑拦截、无效分类重选、资产流水刷新锚点/分页去重/删除反馈及转账手续费流水方向展示；分类支持多级分支路径与重名区分、按收支类型保留选择及删除/合并后的重选保护；备份将预览审批绑定实际文件与冲突快照，拒绝预览变化和记录余额冲突，旧 JSON/加密/ZIP 预览后复用同一批准内容，ZIP v5 往返重复任务进度并补充偏好类型校验；统计自定义周期按空草稿、重置为全部、单端点禁用处理，周期切换不再强制更改图表；AI 增加自然省钱咨询识别、实际日期覆盖与默认折叠依据、等待期取消与部分内容/回执保留、确认/停止竞态及审计边界；删除返回显式结果并拦截归档/不可用资产，统一各页面撤销与失败反馈；重复任务按任务账本同事务逐期写入、SQLite v46 独立进度表、改期今天/明天起选择、单任务失败隔离与有界重试。验证边界：2026-12-10 已正式发布 v0.0.9（此前交接记录 GitHub Actions #48361739772）；2026-12-15 当时工作区 dev 版本 0.0.5/5 曾编译成功；上述财务/AI 修复及文档、工作流与交付约定调整在获得 2026-12-21 验证授权前未编译、未运行测试；最新构建与测试结果见上一条。

- 2026-12-21：同步工程文档与发布交付配置：`docs/collaboration/skills/android-gradle-serial-verification.md` 设备测试总数对齐脚本 252；`.github/workflows/release.yml` 移除过期默认版本，构建前按已发布正式版标签与显式 versionCode 元数据做严格递增校验（仅 v0.0.9/9 为历史无显式版本码基线，后续草稿写入发布体元数据标记，元数据不可用时失败停止），保留人工发布草稿、签名安全与清理流程；`skills/android-build-debug.md` 补充临时 dev 交付约定及 `scripts/write-build-info.ps1` 构建标识（实际 APK 渠道/版本/SHA-256；提交、工作区脏状态与构建时间仅来自构建成功后 `-Capture` 写入且与该 APK SHA-256 绑定的显式来源，缺失或不匹配时写 `unknown`，不从当前仓库或文件时间反推），不改变固定输出路径、不扩展外发。本轮未运行构建、测试、验证脚本、安装或发布。

- 2026-12-15：重复记账按任务账本逐期同事务写账单、资产、实际完成日和下一期；SQLite v46 以独立表区分未执行、实际完成及旧任务进度未知。改期不再用旧未来游标拦截新首期，旧任务今天可能入账时可核对日期选择今天或明天起。完整/云备份保留 ZIP v5，附加可选进度并按任务身份重映射。新增改期、并发、故障回滚和恢复回归源码；该重复任务进度改动本身未运行构建、测试、安装或真机验证。

- 2026-12-10：用户确认分享和恢复问题已修复，并要求将本轮源码推送至 GitHub `master`。本次提交包含归档账户详情、应用与云操作诊断日志、旧分类账本 ID 的恢复兼容、相关测试源码及文档。此前签名 Release 构建已成功；本次仅提交源码，不上传用户诊断日志、APK、临时地址或本机配置，不改版本、不触发 Release。

- 2026-12-10：按用户要求重新构建含旧分类账本 ID 恢复兼容修复的签名 Release，`assembleEverydayRelease --no-parallel` 成功（1分30秒）。临时版本 `0.0.8 / 8`，源码版本未改；包名、非 debuggable、签名证书与既有正式版一致，APK 更新且下载哈希校验通过。临时副本约一小时后删除。未运行单测、安装或真机恢复验证，未发布 GitHub。

- 2026-12-10：用户提供的坚果云诊断日志显示，云端列表、下载、完整性校验、解密、重建 ZIP 均通过；在本地数据库预检中，旧分类账本 ID 缺少映射导致 `requiredId` 中止。完整/云备份恢复仅对分类历史字段增加本机主账本兜底，跳过其差异比较；新导出副本将失效的分类账本标记修正为源主账本 ID。账单、资产与分类父子关系仍按原映射及校验处理，不需迁移或重建既有备份。既有隔离备份测试补覆盖重映射、历史分类 ID、流水引用和重复恢复；未构建、运行测试或真机验证。

- 2026-12-10：按用户要求串行构建含归档账户详情、关于页诊断日志及云备份/恢复阶段日志的签名 Release，`assembleEverydayRelease --no-parallel` 成功（5分15秒）。仅通过临时 Gradle 初始化脚本设置 `0.0.8 / 8`，源码版本未改。已核验 `com.example.cardtally.release`、非 debuggable、签名证书与 GitHub `v0.0.8` 一致，下载文件 SHA-256 与本机 APK 一致；临时副本约一小时后删除。未运行单测、安装或真机验证，未发布到 GitHub。

- 2026-12-10：补齐云诊断逐阶段记录：手动/自动备份、恢复预检和确认恢复各使用一次性随机操作编号，保存阶段开始、结果和单调时钟耗时。覆盖导出、压缩、加密、上传、读回校验、快照发布和保留清理；恢复区分云端清单、附件下载、校验、解密、解压、ZIP 重建、缓存、本地 ZIP 解析与数据预检/合并。重复成功阶段及可恢复警告限量，最终失败始终带失败阶段和可用 HTTP 方法/状态。诊断仍由关于页开关控制，不改变备份格式和恢复规则；新增阶段采样及取消/失败相关 JVM 测试源码，未构建或运行测试。

- 2026-12-10：关于页增加全应用诊断日志的记录开关、TXT 导出和确认清空。默认关闭、两份各128KiB文件轮换，日志与开关不进入备份；记录启动/页面/崩溃、数据库及关键财务操作、AI、更新、本地和云备份。云恢复记录保管库、清单、下载、完整性校验、重建 ZIP、缓存或本地预检/合并阶段和安全错误字段，不改变备份文件或恢复逻辑。移除 AI 原响应和异常原文的 Logcat 输出。新增诊断隐私/轮换测试源码；未构建、执行测试或真机验证。

- 2026-12-07：包含归档账户详情与右上角取消归档/删除的 dev Debug，使用仓库 Wrapper 串行执行 `:app:assembleEverydayDebug --no-parallel --console=plain`，2分37秒构建成功。APK 为 `com.example.cardtally`、0.0.5/5、28705975 字节；日常路径与 dev 产物 SHA-256 一致、CardTally v2 签名验证通过。临时下载 HTTP 200，完整下载哈希与本机产物一致，系统定时器约 1 小时后仅删除本次公开副本。未运行测试、安装或真机验证，未提交或发布。

- 2026-12-07：已归档资产可点击进入 `AssetRecordsFragment`，按当前资产池的账户 ID 读取余额、历史和归档状态，保留现有流水分页及账单详情。顶部仅向所属账本显示取消归档和删除，隐藏归档账户的编辑、更多、记一笔与转账；成功返回刷新列表，列表左滑与详情共用 `ArchivedAssetActions`。归档删除在原事务中补查账单和有效撤销的来源/转入资产 ID，并保留旧来源名称及无 ID 的转入名称保护；取消归档仅更新所属且仍归档的账户。扩展既有隔离数据库测试源码覆盖改名后的转入资产和有效撤销、重复恢复；未构建、运行测试、安装或真机验证。

- 2026-11-17：按用户要求串行构建包含图标手动二选一和WebDAV二维码分享/扫码导入的最新dev Debug，仓库Wrapper Gradle8.13执行 `:app:assembleEverydayDebug --no-parallel --console=plain` 成功（2分33秒）。APK为com.example.cardtally、0.0.5/5、28702543字节；日常路径与dev变体SHA-256一致，CardTally v2签名验证通过。临时下载HTTP200且完整下载哈希与构建产物一致，已安排系统定时器约一小时后仅删除本次公开APK副本，原产物保留；临时地址不写仓库。未运行JVM/设备测试、安装、真机扫码/图库/分享、真实WebDAV请求、release构建或提交上传；编译成功不代表已验证实际交互。

- 2026-11-17：按用户确认新增云备份「分享二维码／扫码导入」。分享当前表单HTTPS地址/用户名/登录密码/目录，备份加密密码默认不携带，可勾选并确认额外风险后携带；二维码不加密。ZXing4.3.0本机生成/相机/图片识别，专用v1格式与2000字节上限、严格字段及共用连接校验，图片16MB/采样最长2048，后台执行与离页取消。相机按需请求权限、只返回进程内一次性token；敏感弹窗/相机FLAG_SECURE，不把二维码原文写日志或待返回Intent。确认导入只填表单，未带备份密码清空旧值、取消表单保存密码和自动备份勾选、保留keep，清除旧列表及预检，不改已保存配置/任务，不自动联网/恢复；分享PNG经FileProvider专用cache路径，超过一小时文件下次进入或分享时清理，非定时删除。新增11项JVM测试源码及中英文/README/设计/决策/入口说明；保留既有未提交图标二选一改动。未构建、运行测试、安装、真机扫码/图库/分享或访问WebDAV，现有APK未更新；依赖解析及实际交互仍未验证。

- 2026-11-15：按用户要求将外观→应用图标改为仅手动白底/深底二选一，移除两个跟随选项及系统/应用配色读取。保留theme_prefs/launcher_icon_mode整数0/1、即时保存及MainActivity.onStop非配置重建时应用别名；原API33+批量/旧版先启用后禁用、失败回滚和应用ID隔离不变。旧跟随值2/3首次读取时按本机LauncherDark是否显式启用固定为深底/白底并保存，旧备份恢复同规则；缺失/未知值默认白底，已有手动选择保持。中英文说明、README/设计/入口同步，原4项策略测试源码改为默认/未知、固定选择、迁移与迁移后固定覆盖。未构建、运行测试、安装或真机验证，现有APK未更新；桌面缓存及真实升级迁移仍待设备验证。本条取代此前图标四选一与跟随主题规则。

- 2026-11-07：按用户要求整理本会话累计改动，准备提交并推送 GitHub master：AI 入口双样式/默认独立圆形/默认左侧及左右位置、菜单拖拽排序与触摸拦截修复、资产选择弹窗从顶部打开，以及相关测试源码、分组计数和文档。上传前远端 master 与本地基线一致，静态差异检查通过；范围不含 APK、本机配置、签名材料或临时下载地址，不修改版本、工作流，不创建或触发 Release。最新 dev 已编译成功；本次不补跑构建、测试或安装，真实拖拽与页面交互仍未设备验证。

- 2026-11-07：按用户要求构建包含菜单拖拽拦截修复的最新 dev Debug，仓库 Wrapper Gradle8.13 串行 `:app:assembleEverydayDebug --no-parallel --console=plain` 成功（33秒）。APK 为 com.example.cardtally、0.0.5/5、24423752字节；日常与 dev 变体 SHA-256 一致，CardTally v2 签名验证通过。临时链接 HTTP200，完整下载哈希与构建产物一致；系统定时器约1小时后仅删除本次公开APK副本，原产物保留，临时地址不写仓库。未运行 JVM/设备测试、安装、真机验证、release构建或提交上传；编译成功不代表已验证真实拖拽手势。

- 2026-11-07：按用户反馈修复菜单排序手柄拖拽的事件冲突。BottomNavigationOrderAdapter 移除从 handle.parent 发起的 requestDisallowInterceptTouchEvent(true)，保留 DOWN→ItemTouchHelper.startDrag，由框架仅禁止外层滚动父容器拦截，避免同时阻止 RecyclerView 接管后续 MOVE；不改手柄大小、排序合并、保存或导航规则。扩展既有 AiNavigationStyleTest 排序场景源码，用 Espresso 窗口级触摸注入覆盖连续立即/按住拖动、松手保存、外层页面不滚动、未移动即取消后顺序不变及再次拖动，设备测试数量不变；原读屏操作断言仍保留。设计/入口补充触摸归属约束。仅源码复核，未构建、运行测试、安装、真机验证或提交；尚未实测确认用户报告是否完全消除，现有 APK 不含本次修复。

- 2026-11-06：按用户要求编译包含 AI 左右位置及菜单排序的最新 dev Debug，仓库 Wrapper Gradle8.13 串行 `:app:assembleEverydayDebug --no-parallel --console=plain` 成功（1分49秒）。APK 为 com.example.cardtally、0.0.5/5、24251048字节；日常路径与 dev 变体 SHA-256 一致，CardTally v2 签名验证通过。临时公开下载 HTTP200，完整下载 SHA-256 与构建产物一致，系统定时器已安排约1小时后仅删除本次公开APK副本，原构建产物保留；临时地址不写入仓库。未运行 JVM/设备测试、安装、真机验证、release构建或提交上传；排序实际拖拽与页面表现仍待设备验证。

- 2026-11-06：按用户确认在底部菜单样式页新增菜单排序卡片，56dp最小行高/48dp手柄，ItemTouchHelper仅手柄拖动、结束保存，并提供读屏上移/下移及恢复默认顺序。只列可见菜单内入口，AI仅菜单内参与；完整5项顺序用稳定key逗号字符串保存到 bottom_navigation_prefs/item_order，未知/重复丢弃、缺项补齐，mergeVisible保留隐藏/独立入口槽位，备份类型校验同步。MainActivity先按排序重建原ID/图标/标题并直接恢复勾选，再应用显隐；不触发页面切换、不改默认启动页、AI左右或总开关，浮动/吸附共用顺序及原有避让。设置重建回绑，离开释放拖拽/适配器。中英文/README/设计/入口同步；新增6项JVM测试源码，扩展既有AI导航设备用例覆盖排序控件、重建、隐藏/独立AI、恢复默认及已选AI重排不跳页，设备数量不变。仅源码复核，未构建、运行测试、安装、真机验证或提交，现有APK尚不包含左右位置与菜单排序。

- 2026-11-06：按用户确认新增「底部菜单样式→AI 入口位置」左右单选，仅独立圆形样式显示，默认左侧。AiEntryPosition 缺失/未知回退 LEFT，显式左右值保留，以 bottom_navigation_prefs/ai_entry_position 字符串保存并纳入既有备份类型校验。MainActivity 移动原 AI 圆形 View 到胶囊前/后，不改变菜单内部顺序、页面切换或选中态；悬浮/吸附均支持，12dp内侧间距与吸附8dp外侧边距随左右镜像，吸附上下4dp和整行避让沿用。切回菜单内隐藏位置组但不清除选择，关闭 AI 总开关同样保留位置。中英文/README/设计/入口同步，新增3项JVM测试源码并扩展既有AI导航设备测试覆盖默认左侧、右侧保存/重建、样式切换保留、左右×悬浮吸附的边距与显隐；设备测试数量不变。仅源码复核，未构建、运行测试、安装、真机验证或提交，现有APK不包含本次左右位置设置。

- 2026-11-06：按用户要求构建最新 dev Debug，包含 AI 入口双样式/默认独立圆形及资产选择弹窗不定位已选账户。使用仓库 Wrapper Gradle 8.13 串行执行 `:app:assembleEverydayDebug --no-parallel --console=plain`；首次下载并编译时触发工具 120 秒超时，确认原客户端退出后延长时限重跑，17 秒 BUILD SUCCESSFUL。日常与 dev 变体 APK 同为 com.example.cardtally、0.0.5/5、24246255 字节，SHA-256 一致，CardTally v2 签名验证通过。临时公开下载返回 HTTP 200，完整下载哈希与构建产物一致；已安排系统定时器约 1 小时后仅删除本次公开 APK 副本，原构建产物保留，不在仓库保存临时地址。未运行 JVM/设备测试、安装、真机验证、release 构建或提交上传。

- 2026-11-06：按用户后续确认，资产选择共用弹窗移除首次打开定位已选账户的 revealSelected/scrollToPosition 分支，新开从列表头（可用的「不选择」或首个分组标题）展示；保留勾选/高亮、分组排序、搜索/列表重建恢复和普通记账/重复记账/默认资产设置各自回调。AI 入口缺失或未知样式默认改为独立圆形，显式保存的菜单内/圆形选择不变，不自动开启 AI 显示总开关。同步 README/设计/入口，扩展既有 JVM/AI导航及资产弹窗设备测试源码覆盖新默认、已存菜单内重建保留与列表首项展示，测试数量不变。仅源码复核，未构建、运行测试、安装、真机验证或提交，现有 APK 未更新；本条取代上一条中的「默认菜单内」。

- 2026-11-06：按用户确认保留菜单内与独立圆形两种 AI 入口，在「我的→偏好设置→底部菜单样式」新增独立单选组，默认菜单内；选择立即保存，重建后按偏好回绑，与悬浮/吸附位置设置互不覆盖。AiNavigationButton 沿用机器人图标及浅/深/图片背景的实底中性色，右侧圆形与左侧胶囊共用 nav_shell；关闭 AI 恢复左栏全宽但保留选择，资产显隐仍独立。MainActivity 统一导航/开关与选中态，保留隐藏原生 AI 项的勾选并抑制左栏选中胶囊；重复点击不重建当前页，待提交的同目标切换去重。吸附仍整行卡片贴底且页面止于整行之上，悬浮滚动/FAB/输入区沿用整行实测避让。偏好 bottom_navigation_prefs/ai_entry_style 纳入既有备份及字符串类型校验，中英文摘要/README/设计/入口同步。新增3项JVM与3项隔离设备测试源码，设备main-layout组16→19、总数170→173；仅源码复核，未构建、运行测试、安装、真机验证或提交，现有APK未更新。

- 2026-11-01：按用户要求整理本会话累计修改，准备提交并推送GitHub master：Gradle Wrapper补齐与发布工作流统一、README云备份保留规则澄清、账本会话隔离和持久历史上下文（含跨API发送）、SQLite v45与备份ZIP v5及相关测试源码。上传前远端master与本地基线一致，静态差异检查通过；不含APK、本机配置、签名材料或临时文件，不改应用版本，不触发Release。未执行构建、测试、安装或真实AI服务验证，现有APK未更新。

- 2026-11-01：按用户确认调整账本会话及持久历史。SQLite v45新增会话ledger_id，新会话绑定账本、列表/消息按账本隔离；旧会话与已删除/合并来源账本会话保持待归属，显式选择账本且不能重绑。页面账本变化取消旧请求并恢复目标账本最近会话；回调核对会话/账本。普通与工具请求从同会话文本重建近期上下文（最多80条/48000字符，过滤错误/未完成/推理），重新打开和跨API仍发送财务历史，配置页中英文提示；不恢复旧工具链或原生确认。完整/云备份ZIP v5映射会话账本，兼容v2–v4与旧JSON空归属。新增上下文JVM测试源码、扩展原会话设备用例与版本断言，未执行构建、测试、安装或真实服务请求，APK未更新。

- 2026-11-01：补齐 Gradle 8.13 官方 Wrapper JAR，以官方公布的 SHA-256 核对来源；`.gitignore` 为该 JAR 放行，两个启动脚本对齐官方 8.13 版本并恢复 `gradlew` 可执行权限，发行包配置增加官方 SHA-256。发布工作流改用 `./gradlew`、显式启用 Wrapper 校验，Gradle Action 固定到官方 v6.4.1 对应提交；不再独立指定 Gradle 版本。README 补充首次下载与无需本机安装 Gradle 的说明。未执行 Gradle、应用构建、测试、安装或发布，现有 APK 未更新。

- 2026-11-01：按用户要求整理资产详情「记一笔」三类型默认账户修复、现有测试源码扩展及业务/入口说明，准备提交并推送GitHub master。上传前远端master与本地基线一致，静态差异检查通过；同时保留已有最新dev构建记录。范围不含APK、本机配置、签名材料或临时下载链接，不改应用版本/工作流、不触发Release。未补跑构建、测试、安装或真机验证，现有APK不包含本次默认账户修复。

- 2026-11-01：按用户确认扩展资产详情「记一笔」默认账户：newAssetRecordInstance同时初始化支出、收入及转账转出方为入口资产，转入方留空；沿用各类型独立记忆，用户改选/收支清空及页面重建优先，不改全局默认、普通新增/编辑或详情直接转账入口。同步业务规则/入口，扩展现有RecordAssetSelectionMemoryTest源码覆盖未访问类型重建、三类型初值、手动更换/清空后切换与重建及全局默认不变，测试数量不变。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-11-01：按用户要求编译最新dev（8221d02，含资产初始/调整余额流水及备份兼容），本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（2分钟）；wrapper缺少JAR，沿用本机Gradle。APK为com.example.cardtally、0.0.5/5、24238787字节，日常路径与dev变体及临时公开副本SHA-256一致，CardTally签名验证通过。临时下载HTTP200，systemd定时器已安排1小时后仅删除公开APK副本，原构建产物保留；不在仓库记录临时链接。未运行测试、安装、真机验证、release构建或再次上传GitHub，余额历史及恢复交互仍待设备验证。

- 2026-11-01：按用户要求整理资产初始/调整余额流水、v44数据库升级、v4备份兼容、相关测试源码/验证清单及README目标文案，准备提交并推送GitHub master。上传前远端master与本地基线一致，静态差异检查通过；范围不含APK、本机配置、签名材料或临时下载链接，不改应用版本/工作流、不触发Release。未补跑构建、测试、安装或真机验证，现有APK未更新。

- 2026-11-01：按用户确认新增资产详情「初始余额 / 调整余额」条目。SQLite v44 独立 `asset_balance_events` 保存资产ID、种类、日期/时间戳和前后整数余额；新增/复制资产与初始条目同事务，手动改余额按事务内旧值追加差额条目，元信息编辑和普通账单余额事务不额外留调整。旧资产升级只建空表/索引、不补造历史；共享按ID读、归档保留、删除级联。`AssetHistoryRepository` 对账单/余额事件做联合SQL稳定游标分页，`AssetHistoryAdapter` 复用原行布局和普通账单详情入口，事件只读、中性有符号金额并显示前后余额，不计日汇总/收支/分类统计，不新增还款/月筛选。完整/云备份ZIP v4携带事件与来源映射，重映射资产ID并去重，不重放差额；兼容缺表的v2/v3、v4缺表失败，预检/完成展示新增事件数；旧JSON仍按旧规则兼容。新增4项JVM、8项隔离SQLite、2项展示及3项备份测试源码，同步14组设备清单与总数157→170，并调整分类目录测试保留当前结构版本。业务决策/设计/README/入口已同步；README同时落实用户前述“打造一款好用、好看的记账软件”目标。仅源码复核，未构建、运行测试、安装、真机验证、提交或上传，现有APK未更新。

- 2026-10-31：按用户要求整理本轮资产改名展示修复、测试源码及相关文档，准备提交并推送 GitHub master。上传前远端 master 与本地基线一致，静态差异检查通过；范围不含 APK、本机配置、签名材料或临时下载链接，不改版本/工作流、不触发 Release。未补跑构建、测试、安装或真机验证，现有 APK 不含本次修复。

- 2026-10-31：修复资产改名后账单条目仍显示旧名称。新增纯展示 `RecordAssetDisplay`，按资产 ID 优先取当前名称（含归档），缺失/无 ID 或当前名为空时回退原名称快照。账单首页、日历、搜索、统计明细及资产流水向共用 `DateGroupAdapter.RecordViewHolder` 传入名称映射，转账标题双方独立解析；复用适配器更新分页数据时同步映射，账单返回 onResume 重读。保留资产流水的账本归属标签及无资产条目隐藏，不修改数据库、历史快照、绑定 ID、金额或余额，也不调整搜索匹配规则。新增7项JVM测试源码并扩展既有条目展示设备用例，覆盖收支/转账改名、回退/无资产、同名ID隔离、归档及刷新映射。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-29：按用户要求整理本会话累计改动准备提交并推送GitHub master：三页FAB共用显隐、环图居中/动态角度/精选标签/全分类独立扇区与柔和配色、周期切换记忆/重置可确认、统计卡片8dp间距、桌面图标四选一及相关测试源码和文档。上传前远端master与本地基线一致，静态差异检查通过；范围不含APK、本机配置、签名材料、临时下载链接，不改版本或工作流、不触发Release。最新dev已编译成功，本次不补跑构建/测试；桌面迁移和实际页面交互仍待设备验证。

- 2026-10-29：按用户要求编译当前最新dev，包含桌面图标四选一及近期统计修复。本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（1分51秒），APK为com.example.cardtally、0.0.5/5，日常与dev变体SHA-256一致，CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub。桌面别名切换及旧快捷方式迁移仍待设备确认。

- 2026-10-29：按用户要求新增外观→应用图标独立四选一：白底小猫（默认）、深底小猫、跟随手机系统、跟随应用设置，含原图/深底预览及桌面兼容性说明；深底图仅替换外部底色，不反转猫脸/账本。LauncherIconPolicy负责选择，LauncherIconHelper复用ThemeHelper解析纯色/图片配色，系统模式独立读系统uiMode；偏好theme_prefs/launcher_icon_mode参与完整/云备份及旧整数恢复，重建后按偏好回绑。MainActivity.onStop非配置重建时同步应用ID隔离的白/深Launcher别名，默认只启用白底；API33+批量、旧版先启用后禁用，失败尝试回滚，MainActivity保持启用/可显式访问，无新权限/后台服务。桌面可能延迟刷新或需重加旧快捷方式；未运行时的系统变化需下次访问并离开同步，系统设置图标可保持白底。不自动增加monochrome层。新增4项纯策略测试源码；仅源码/资源复核，未构建、运行测试、安装或真机验证，桌面迁移/入口切换仍待设备确认，现有APK未更新。

- 2026-10-28：收紧统计页汇总卡片到图表卡片间距。移除item_statistics_type_page中首张card_statistics_chart重复的8dp顶部margin，保留fragment_statistics的ViewPager2外层8dp，实际间距16→8dp；支出/收入及环图/折线共用，不改卡片内部padding、图表高度、排行榜间距或分页逻辑。同步DESIGN，仅源码复核，未构建、运行测试、安装或真机验证，现有APK未包含此调整。

- 2026-10-28：按用户要求取消环图自动“其他”合并。LedgerAggregationHelper移除maxSlices/otherLabel参数，每个非零分类独立扇区，按绝对金额降序、完整总额及源标签保留；真实Other分类不受影响。StatisticsFragment取消四扇区/灰色汇总逻辑，扩展八种浅/深柔和配色，更多分类派生色相、保留饱和度和明度。LedgerDonutChartView独立限制标签候选最多四项（集中分布两项），全部扇区继续绘制，避免分类多时标签搜索失控。不改查询/金额/排行榜，不增加完整构成入口。更新原3项汇总测试源码并增加真实Other/零金额及32分类用例；仅源码复核，未构建、运行测试、安装或真机验证，现有APK未包含此修改。

- 2026-10-28：修复自定义周期重置后确认禁用。空起止草稿可确认，单端点仍禁用；重置移除写死false，统一使用canApplyPeriodSelection。确认空范围归一为原ALL预设，顶部自定义标签选中且回调不覆盖ALL；重新打开ALL显式用空草稿，不显示内部记录边界。取消无应用，不影响已保存图表类型、查询规则或财务数据。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未包含此修复。

- 2026-10-28：修复统计切换周/月/年总回折线图。移除周期按钮的强制LINE及自定义按钮/周期弹层的强制PIE赋值；currentChartMode只保存用户选择，updateChartModeUi对自定义/全部派生饼图回退，不覆盖选择。applyLedgerState无论周期都恢复原chartMode，沿用现有Bundle字段，切回周/月/年恢复对应类型；不新增全局偏好，不改图表样式、统计数据或排行榜。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未包含此修复。

- 2026-10-28：按用户要求编译包含labelLine端点对齐、完整名称换行、前两项合计90%精选标注及200dp紧凑环图的最新dev。本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（46秒），APK为com.example.cardtally、0.0.5/5，日常与dev变体SHA-256一致，CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub。实际排布仍待设备确认。

- 2026-10-28：按用户接受的ECharts labelLine设计方向继续优化环图，仅参考布局、不引入图表库。标签由卡片边缘改为贴短引线端点，完整叶子名/同名路径以StaticLayout换行、实测高度避碰，取消名称省略；短引线首段限制外半径0.95倍，两标注优先左右分置及水平中心附近。至少三项且最大项≥85%或前两项合计≥90%只标前两项，覆盖截图57.5%+37.9%场景；小项扇区/原顺序比例及统计查询不变。图表高度224→200dp（随字体增高），最大路径半径67→63dp；保留柔和配色、总额与读屏，不增加完整构成入口、不改排行榜。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未包含此轮改动。

- 2026-10-28：按用户要求编译包含三页FAB共用显隐及环图居中/动态旋转/精选标签/低饱和配色的最新dev。本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（1分34秒），APK为com.example.cardtally、0.0.5/5，日常与dev变体SHA-256一致，CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub。实际动画及图表排布仍待设备确认。

- 2026-10-28：按确认方案优化统计环图，不增加“查看完整构成”入口。LedgerDonutChartView缓存居中圆环/动态起始角与单折点标签布局，拒绝穿环及交叉；至少三项且最大占比≥85%时只标金额前两项，其他情况空间不足再精简，小扇区/顺序/比例和原四扇区汇总不改。短分类名+占比14sp，同名用路径，完整名/占比可读屏；中心本期支出/收入及完整金额，长金额或大字体放不下时移到环下。新增专用低饱和明亮浅/深配色，“其他”浅灰，不改收支语义色/排行榜/查询。环图224dp并随字体增高，标题16sp、切换48dp及明确读屏文案。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-28：统计、资产页加号接入账单共用显隐逻辑。抽取ScrollingFabController统一24dp方向阈值、完全停止1.5秒恢复、Material动画/隐藏交互及生命周期清理；LedgerFloatingActionsController保留翻月与回顶规则。两页外层改为FabScrollView，使用触摸/惯性和non-touch结束事件，不覆盖统计分页监听；资产pickerMode仍隐藏且不绑定。按钮位置/点击功能/导航避让和数据规则不改。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-27：按用户要求整理本轮录入页顶部/紧凑金额区、卡片12dp间距及四个一级页共用滚动尾垫的源码、测试源码和文档，准备提交推送GitHub master；上传前远端与本地基线一致，静态差异检查通过。提交范围不含APK、本机配置、签名材料或临时下载地址，不改版本/工作流，不补跑构建或测试、不触发Release。最近dev构建包含录入页间距及我的页避让，但尚不包含最后的四页共用逻辑；该共用改动仍仅源码复核，未构建或设备验证。

- 2026-10-27：按用户要求将我的页滚动避让推广为账单/统计/资产/我的四页共用NavigationScrollTail，替代SettingsScrollTail和旧LedgerScrollTail。MainActivity显式匹配各页整页容器，悬浮实测菜单遮挡高度+12dp、吸附/隐藏12dp，不累计尾垫；移除四页旧固定尾垫及统计外层内容额外16dp底部padding。保留clipToPadding=false、悬浮全高、月页绑定后重新应用、分页及滚动位置契约，不改日内/资产/图表内层列表、FAB、AI输入区或菜单布局。原设置策略5项测试源码改名为共用策略测试，移除已废弃账单策略及其4项旧规则测试源码，设计/入口同步。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-27：按用户要求编译包含录入页上下卡片12dp间距统一、我的页悬浮/吸附动态滚动尾垫的dev。本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（18秒），产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub，实际滚动显示仍待设备确认。

- 2026-10-27：按用户两种底栏截图修复「我的」末尾卡片滚动避让。移除fragment_settings_v2写死96dp尾垫，基线改12dp；MainActivity仅为SettingsFragment根ScrollView接入SettingsScrollTail，悬浮尾垫为实际nav_shell高度减顶部透明阴影留白再加12dp，吸附/隐藏仅12dp，不累计padding。保留悬浮页面全高与clipToPadding=false，内容仍可从菜单下方经过，滚到底最后卡片位于菜单上方12dp；不改其他页面、FAB或菜单位置/样式。新增5项纯计算JVM测试源码并同步设计；仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-27：按用户截图将录入页菜单卡片到分类卡片的间距与分类到备注卡片统一为12dp。共用壳appbar改为顶部8dp/底部0dp内边距、最小高度56dp，移除原底部额外8dp留白；类型卡片/返回按钮位置尺寸不变，转账区沿用同一间距，备注卡片和键盘不动。同步设计与既有布局测试源码断言；仅源码复核，未构建、运行测试、安装或真机验证，现有APK不含本次间距修正。

- 2026-10-27：按用户要求编译包含录入页顶部类型切换、紧凑备注金额卡片及币种垂直居中的dev。使用本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（31秒），产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅移除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub。

- 2026-10-27：按确认Demo调整新增/编辑共用录入壳：移除独立标题及宿主标题赋值，支出/收入/转账卡片与独立返回按钮同处顶部；分类/转账内容约束改接appbar。备注金额卡片保持16dp两侧边距，上下padding改8dp并去掉元信息行前4dp间距，备注14sp/金额26sp/币种17sp；金额行关闭基线对齐，币种与数字去字体额外留白后垂直居中，保留48dp点击区、长金额缩放及原保存/草稿逻辑。同步设计及既有布局/再记设备测试源码断言。仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-27：按截图修复快捷新增分类多项一级图标误用兜底。RecordCategoryAddSheetFragment.iconResource改用TablerIconCatalog.resourceId(context, name)完整资源解析，替代只覆盖少量名称且未识别时直接返回tabler_category的旧单参数重载；一级网格/归属摘要/父子图标预览共用该入口，仅确实缺失时回退ic_category_other。不改分类数据、共享图标库或其他页面。仅源码复核，未构建、运行测试、安装、真机验证或推送，现有APK未包含此修复。

- 2026-10-27：按用户要求编译已上传685ba2c的最新dev，包含一级分类图标网格、常驻新一级图标/名称输入及IME等待衔接。Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（1分钟），产物com.example.cardtally、0.0.5/5；日常APK与dev变体SHA-256一致，CardTally项目签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或再次推送，实际键盘动画和小窗显示仍待设备确认。

- 2026-10-27：按用户要求整理当前累计源码/测试源码/文档准备上传GitHub master：账本管理单项操作与原子批量合并、新建账本表单UX、记一笔快捷新增分类及一级图标/IME衔接、已有统计周期金额修复。上传前远端master与本地基线一致，静态差异检查通过；提交范围排除APK、本机配置、签名材料和临时链接，不改版本或工作流，不补跑构建/测试、不触发Release。此前快捷新增dev已编译，但最新一级分类图标/常驻输入/IME等待改动尚未编译，真实设备交互及测试断言仍待验证。

- 2026-10-27：按用户截图调整快捷新增分类的一级选择和图标交互。已有一级改上图标/下14sp名称三列网格、选中底色+勾选；列表下方常驻新一级图标+名称输入，移除新建展开按钮。聚焦/输入新名称或选择其图标启用新草稿并清除已有选择，选择已有项清空新名称；表单归属行保留前置图标+尾箭头，parentIcon/pendingIcon随草稿恢复，通过addLeafCategoryForRecord可选newParentIcon参数同事务保存新父图标，同名复用不覆盖原外观。两处图标入口清焦点/收IME后，用Insets可见性、动画结束及连续稳定窗口帧等待再打开，不用固定延时；本宿主局部将图标浏览器设实底24dp顶角、75%恢复窗口高度、内容弹性滚动及导航避让，返回不自动唤起键盘，切换正文/关闭/停止清理待开请求。共享IconPickerDialog未改。更新既有弹层/分类树测试源码验证常驻输入/图标及新父图标保存和同名不覆盖，用例数量不变；设计/入口/中英文同步。仅源码复核，未构建、运行测试、安装或真机验证，IME实际动画及小窗仍待设备确认，现有APK未更新。

- 2026-10-27：按用户要求编译包含记一笔分类尾部添加入口、同弹窗一级选择/新增及父子原子保存的dev，Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（57秒）。产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally项目签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本；未运行测试、安装、真机验证、release构建或上传GitHub，新增分类交互及测试断言仍待运行验证。

- 2026-10-27：按Demo实现记一笔页内快捷新增分类。快速网格末尾追加＋添加分类，标准列表尾部等价入口；仅录入/编辑宿主显式启用，空列表仍可添加、转账隐藏、入口不参与选中/拖拽/排序ID，重复记账旧宿主不变。新增RecordCategoryAddSheetFragment复用CategorySheetUi实底圆角/75%限高，一个弹窗内切换名称/图标/归属表单与同类型一级选择/暂拟新一级；草稿重建恢复，取消无写入。DatabaseHelper新增父级选项/新增叶子门面，CategoryWriteRepository最终事务内创建或复用父类并新增/复用叶子，失败全回滚，不覆盖同名项外观；排除被账单/有效撤销/重复任务直接引用的父级候选并事务重校验，复用层级约束。保存后FragmentResult刷新并定位选中叶子，不清空金额/备注/资产/日期/照片；维护openSheet和金额键盘，恢复时不重复打开旧分类树弹层。扩展既有分类树/分类弹层/快速网格测试源码覆盖原子失败、同名复用、类型/引用保护、一级草稿重建取消及尾项排序隔离，用例数量不变。中英文/业务规则/设计/入口同步；仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-27：按用户要求编译包含新建/编辑账本表单UX优化的dev，Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（1分30秒）。产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally项目签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub，表单实际交互和新增测试断言仍待验证。

- 2026-10-27：按用户确认优化新建/编辑账本表单UX。名称改常驻14sp标签+16sp下划线输入/示例提示，图标独立更换文字；资产卡改共用已有资产优先、右侧单选、16sp标题/14sp说明，共用组区域用缩进替代竖线/重复分隔线，摘要最多两成员名称+账本总数，选择弹层/读屏保留完整成员。修复独立/共用往返清空非默认组的问题并保留重建草稿；空白名称/无有效共用组禁用提交，提交/成功状态阻止重复创建，失败恢复编辑。新增工具栏/系统返回草稿放弃确认、创建后自动切换提示（编辑隐藏），弹层随视图销毁清理；不改数据库或资产归属规则。扩展既有LedgerSetupFormTest源码验证空名禁用、非默认组往返/重建、返回确认及重复点击不重复创建，用例数量不变。中英文/设计同步；仅源码复核，未构建、运行测试、安装或真机验证，现有APK不包含本次表单更新。

- 2026-10-26：按用户要求编译包含至少两个账本的原子批量合并及单账本弹层禁用按钮暗淡样式的dev，Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（34秒）。产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally项目签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub，批量合并运行行为及新增测试断言仍待验证。

- 2026-10-26：按用户澄清调整单账本操作弹层禁用视觉：不可删除时维持isEnabled=false并以原危险红色40%不透明度暗淡显示，保留红色倾向、不替换为中性灰；移除按钮下额外的主账本不可删除说明。不可合并按钮及箭头同样40%不透明度，保留合并限制说明；仅改LedgerManagementFragment局部，CategorySheetUi、财务保护及事务不变。设计同步，仅源码复核，未构建、运行测试、安装或真机验证，现有APK未更新。

- 2026-10-26：按用户确认扩展同池批量合并为至少两个账本，不再限制恰好两个。管理按钮/提示同步，选择所选账本之一保留（含主账本时只能保留主账本），确认列出全部来源和迁入账单总数；取消无写入，当前账本仅属于来源时成功后切到目标。DatabaseHelper新增mergeLedgersInto门面，LedgerWriteRepository在同一事务校验全部来源并依次迁移/重建共享引用，任一失败整批回滚；单来源旧API委托此路径，资产ID/余额不变。扩展现有隔离资产组测试源码，覆盖多来源含池根/未选成员、主账本保留、非法输入/跨池/主账本来源拒绝及第二来源触发器失败回滚，测试用例数量不变；决策/设计/中英文同步。仅源码复核，未构建、运行测试、安装或真机验证，现有APK及临时链接不含本次扩展。

- 2026-10-26：按用户要求编译包含管理页点击操作弹层（不切换账本）修正的dev，Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（38秒）。产物com.example.cardtally、0.0.5/5，日常APK与dev变体哈希一致，CardTally项目签名验证通过。临时下载HTTP200，系统定时器1小时后仅删除公开APK副本；未运行测试、安装、真机验证、release构建或上传GitHub。

- 2026-10-26：按用户澄清修正账本/资产管理点击语义：普通行点击改为账本名称操作弹层，不再切换当前账本；行尾箭头提示可进入，提供合并到其他账本/删除账本，主账本及无同池合并目标时禁用并说明原因。直接合并通过validateLedgerMerge筛选目标→来源/保留二次确认；删除复用原确认与事务，只有删除当前账本才回退选择存活账本。右上角改批量管理，原多选/独立账本选择入口保持；单账本流程不污染批量选中集合，返回调整回对应目标选择。数据库及共享CategorySheetUi未修改，中英文/设计同步。仅源码复核，未构建、运行测试、安装或真机验证，上一轮APK和临时下载不包含此修正。

- 2026-10-26：按用户要求编译包含账本/资产管理合并/删除UI及当前统计周期金额修复的dev，本机Gradle8.13串行`:app:assembleEverydayDebug --no-parallel`成功（45秒）。产物com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，项目CardTally签名验证通过。临时下载HTTP200，系统定时器1小时后仅移除公开APK副本，原产物保留；未运行测试、安装、真机验证、release构建或上传GitHub。

- 2026-10-26：按账本/资产管理Demo优化LedgerManagementFragment及布局：管理/取消文字入口、多选复选框与已选数量/条件说明、跨池置灰、当前账本标签、16sp名称/14sp说明与完整金额分行、固定底部条件启用操作栏。保留目标选择/合并二次确认/删除确认复用CategorySheetUi圆角实底弹层，75%窗口上限、正文滚动/固定操作，大字体或窄屏按钮上下排列；合并显示来源→保留及账单数，删除列出名称/账单数、整池资产删除或共享池保留和不逐笔回滚余额的现有语义。保留主账本保护/同组两账本规则，数据库未修改；管理选择恢复、弹层随宿主销毁清理，中英文/设计同步。仅源码复核，未构建、运行测试、安装或真机验证，现有APK不含本次UI更新。

- 2026-10-26：修复统计周期弹层每日金额全零。StatisticsFragment.renderPeriodSheet此前仅构建日期格子、未填收支；现按42格可见日期范围（含前后月）调用当前账本getDailyTotals，一次汇总后按ISO日期填入收入/支出，沿用分转元及转账手续费计支出规则。打开、翻月、选择/重置日期均走同一渲染入口，不受临时选区过滤，无记录才取零；保留未来日期金额隐藏、选区状态、确认/取消和主统计查询。不改数据库及财务数据。本轮仅源码复核，未构建、运行测试、安装、真机验证或上传，上一轮APK不包含此修复。

- 2026-10-26：按用户要求编译最新dev（07f42f5，包含当前分类路径及日历图标修复）。本机Gradle8.13串行执行`:app:assembleEverydayDebug --no-parallel`成功（5秒），包为com.example.cardtally、0.0.5/5；日常APK与dev变体SHA-256一致，CardTally项目签名校验通过。临时下载HTTP200，系统定时器1小时后仅删除公开副本；原APK保留。未运行测试、安装、真机验证、release构建或上传GitHub。用户此前使用GitHub发布包，dev与正式版数据沙箱独立，不自动读取正式版账本。

- 2026-10-26：补上日历账单分类图标。CalendarFragment在重载所选日期时复用同次getAllCategories结果，构建当前分类ID→图标映射并传给CalendarRecordAdapter→DateGroupAdapter.RecordViewHolder，与账单首页复用同一图标绑定及兼容回退；返回页面/切换日期重建映射，后续分页复用。不改路径展示、历史快照、分类图标存储或转账图标。本轮仅源码复核，未构建、运行测试、安装、真机验证或上传，上一轮APK及临时副本不包含此次图标修复。

- 2026-10-26：按用户要求编译包含分类目标弹层滚动及当前分类路径展示修复的dev。仓库wrapper不可直接执行且缺少GradleWrapperMain，改用本机Gradle8.13执行`:app:assembleEverydayDebug --no-parallel`成功（42秒）；产物为com.example.cardtally、0.0.5/5，日常APK与dev变体SHA-256一致，CardTally项目签名校验通过。临时下载HTTP200并设置系统定时器1小时后仅移除公开副本，原构建产物保留。未运行测试、安装、真机验证、release构建或上传GitHub，实际交互仍待设备确认。

- 2026-10-26：按日历截图修正分类路径展示。新增纯展示RecordCategoryDisplay，按一次读取的全局分类树构建ID→当前完整路径；日历、账单首页及共用DateGroupAdapter的搜索/统计明细/资产流水优先当前分类ID路径，缺失或无ID时回退历史路径→历史名称→旧category。分页复用适配器时同步路径映射，图标/转账/查询范围及财务数据不改，不重写自动目录整理保留的历史快照。新增4项JVM测试源码覆盖新路径优先且快照不变、缺失/无ID回退、空快照回退、同名ID区分与移动父级。本轮仅源码复核，未构建、运行测试、安装、真机验证或上传，现有APK未更新。

- 2026-10-26：修复分类「选择合并目标」的滚动归属。CategorySheetUi新增仅列表使用的listContent，去掉目标列表外层NestedScrollView，让BottomSheetBehavior识别RecyclerView本身；标题/搜索固定，列表开启嵌套滚动并在窗口/IME限高时独立缩小，保留原280dp列表上限及75%弹层上限。预期列表未回顶时下拉只滚动列表，到顶后继续下拉才带动弹层；编辑/合并确认/删除仍使用原滚动正文，不改筛选、回调及合并事务。本轮仅源码复核，未构建、运行测试、安装或真机验证，实际手势衔接仍待设备确认，现有APK未更新。

- 2026-10-26：用户要求上传并触发流水线，经确认按0.0.5/5运行现有Android Release（Debug单测→签名Release→GitHub草稿，不正式发布）。本轮将源码版本更新为0.0.5/5，并包含近期分类目录融合/手动合并/统一弹层、账单吸附底栏留白、我的选项结果右对齐、短菜单完整测量与上下选边、移除S3及对应测试/文档。GitHub当前凭据缺少修改workflow文件的权限，推送被拒后移除本轮workflow默认值修改，保留原工作流并使用显式0.0.5/5参数触发，不扩展授权。提交排除APK、临时地址、本机配置及签名材料；不补跑本机构建/测试，云端结果以对应Actions为准，设备/真实服务验证仍未执行。

- 2026-10-26：按用户要求编译移除S3后的dev，`:app:assembleEverydayDebug --no-parallel`成功（56秒），日常APK与dev变体SHA-256一致、项目CardTally签名验证通过；临时下载HTTP 200，安排系统定时器1小时后仅删除公开副本。未运行测试、安装、真机验证、release构建、访问云存储或上传GitHub；WebDAV及旧配置停用行为仍待运行验证。

- 2026-10-26：按用户“尚未测试，移除S3”要求移除云备份S3入口/类型切换/桶区域令牌等字段、签名器及协议/列表分页分支和2项专用测试源码；仅保留HTTPS WebDAV，未更改备份格式、财务恢复、加密、Wi-Fi约束和WebDAV MOVE防覆盖/坚果云409兼容。CloudConfig仅保留WebDAV字段且拒绝其他类型；旧非WebDAV活跃目标在页面或Worker入口停用，返回空目标、不自动回退另存WebDAV或复用旧凭据。旧加密文件不静默改写，确认保存WebDAV替换旧连接配置、断开清除本机云凭据，均不删除远端文件；旧表单视图状态不带入新版凭据输入。同步中英文资源/README/设计/决策/入口，新增5项配置JVM测试源码。未构建、运行测试、安装、访问真实云服务或上传，现有APK仍含旧S3支持。

- 2026-10-26：按用户要求编译包含共享菜单完整测量及最终上下选边规则的dev，`:app:assembleEverydayDebug --no-parallel`成功（58秒），日常APK与dev变体SHA-256一致、项目CardTally签名验证通过；临时下载HTTP 200，系统定时器1小时后仅删除公开副本。未运行测试、安装、真机验证、release构建或上传GitHub，菜单实际展开与滚动效果尚待设备确认。

- 2026-10-26：按用户最终确认调整共享菜单选边：下方放得全优先下方，下方不足且上方更多时向上，两侧不足选较大一侧限高内部滚动，平局向下；保留双侧极窄时的安全窗口回退。更新对应几何测试源码并增加下方全容纳/双侧同空间边界，当前共10项。未改菜单文字完整测量、选择/保存及摘要布局，未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-26：按用户补充“下方空间不足时可以滑动”修正共享菜单位置策略：优先在下方，能放全则完整展开，放不全就限高内部滚动，不再为放全而优先向上翻转；只有下方连一整项及padding都放不下时回退上方，两侧极窄时窗口内展示。补充对应几何测试源码，当前共8项；未编译、运行测试、安装或上传。

- 2026-10-26：按用户截图修正「我的」共享短菜单展开不全。SettingsFragment的收支颜色/周起始日/图片数量委托SettingsChoiceMenu，使用可见窗口内定位的PopupWindow+ListView；展示前测量完整换行内容、勾选/selector占位及上下padding，不再show后追加padding。200/280dp仅为首选宽度，长文案可在安全窗口内增宽，屏宽不足换行；下方放不下优先上方，两侧不足才限高滚动，极窄侧空间回退窗口内展示。完整容纳时从首项展示，只有溢出才定位勾选项；圆角裁剪整个菜单，窗口/锚点变化重算并清理监听，不滚动底层设置页。选择与保存回调、右侧摘要布局均未改。新增7项纯几何JVM测试源码，并扩展既有主题设备用例验证三项颜色选项完整显示，设备用例数量不变。未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-24：按用户要求编译当前dev，包含分类圆角弹层UX、吸附底栏账单尾部32dp及「我的」结果右对齐。`:app:assembleEverydayDebug --no-parallel`成功（1分38秒），日常APK与dev变体SHA-256一致、项目CardTally签名验证通过；临时下载HTTP 200，系统定时器1小时后仅删除公开副本。未运行测试、安装、真机验证、release构建或上传GitHub；页面效果及交互仍待实际设备确认。

- 2026-10-24：按用户要求将「我的」选项结果移回右侧。SettingsRowLayout显式映射外观/底栏/语言/收支颜色/周起始日/记账模式/默认收支账户/AI配置状态/图片数量10个结果ID，独立14sp次级色尾列放箭头前；标题及真实说明仍在左列，开关与原回调不变。结果按扣除padding、间距和尾图标后的文本空间42%限宽，单行末尾省略，完整text供读屏/原选择页使用；标题可换行，行高自适应，布局变化重算限宽。未改设置值、选择器或保存逻辑。新增2项纯宽度策略JVM测试源码，并扩展既有主题设备用例的10项尾列/描述保留断言，不增加设备测试数量；未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-24：按用户两种底栏对比图收紧仅吸附模式的账单尾部留白。定位为item_ledger_month_page固定112dp尾垫叠加吸附模式页面已预留菜单高度；MainActivity对LedgerFragment整月recycler_records改用LedgerScrollTail策略，吸附可见时32dp，悬浮及隐藏菜单恢复原基线/原动态避让，不改原112dp XML。月页绑定后post重应用，覆盖新月/复用及模式切换，不累积padding；底栏高度、卡片间距、FAB定位/显隐、其他页面及系统导航避让不改。新增4项纯策略JVM测试源码覆盖悬浮基线、大尺寸悬浮、吸附和反复切换。未构建、运行测试、安装或上传，现有APK不含此次修复，实际贴底效果尚待设备确认。

- 2026-10-23：按用户截图确认统一分类UX为圆角底部弹层。新增CategoryEditorSheetFragment和CategorySheetUi，分类管理新增/编辑共用紧凑名称/图标/原色板表单，编辑独立合并/危险色删除及底部保存；图标前景按底色对比度选择，原图标颜色/类型/父级保留。草稿通过savedInstanceState恢复，关闭有确认，合并/删除不隐式保存且取消可回草稿；编辑禁滑关闭。管理目标改可搜索完整路径RecyclerView列表（>5显示搜索），确认先摘要后展开明细，删除同款二次确认；均实底24dp顶角、75%可见空间上限、滚动正文/固定操作及IME/导航避让。IconPickerDialog返回对话框供宿主关闭清理，旧AddCategoryFragment保留但管理页不再路由。数据库/迁移/合并校验未改。新增2项隔离UI测试源码，category-db20/总157。未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-23：按用户要求编译包含融合分类目录及手动分类合并的dev，`:app:assembleEverydayDebug --no-parallel`成功（1分14秒），日常APK与dev变体SHA-256一致，项目CardTally签名验证通过。临时下载HTTP 200，系统定时器1小时后仅删除公开副本，保留原构建产物。未运行测试、安装、真机验证、release构建或上传GitHub；实际旧库迁移及手动合并交互尚待验证。

- 2026-10-23：按用户确认新增手动分类合并。分类管理编辑弹窗新增合并入口，兼容目标完整路径列表→跨账本影响数量/逐项处理确认；CategoryMergePlanner支持叶子/整组递归合并、异名移动、结构冲突/跨类型/祖先后代/层级校验。CategoryMergeRepository事务内重新核对计划及计数，同步账单和撤销快照显示、重复任务、备份导入映射及内部别名，删除源分类；金额/余额等不改。移动叶子保留ID并刷新路径，提交后更新排序偏好。新增6项JVM及2项隔离SQLite测试源码，category-db18项/总155；本轮未构建、运行测试、安装或上传，现有APK未更新。规则见2026-10-23-manual-category-merge.md。

- 2026-10-23：用户确认融合目录及一并整理旧分类。DefaultCategoryCatalog改为15支出一级/91二级、9收入一级/29二级，共144节点，三餐统一餐饮；原177节点移到ReferencedCategoryCatalog仅供明确历史路径映射/备份识别。目录标记升到2，MergedCategoryMigration按已知两级路径移动/合并旧叶子，同步记录/重复任务/撤销及备份导入映射，保持金额和历史名称快照；未知分类/深层子树及不能细分的名称保留，空旧父类仅无引用时移除。持久化别名并在提交后幂等转换分类排序偏好，verification重置同时清理别名。更新目录/追加/映射JVM测试及原4项设备测试源码，备份种子兼容19/177/144。未构建、运行测试、安装或上传，现有APK不含此轮融合。

- 2026-10-23：按用户要求编译旧库分类独立补齐修复的dev，`:app:assembleEverydayDebug --no-parallel`成功（13秒）。日常APK与dev变体产物SHA-256一致，项目CardTally签名校验通过；临时下载HTTP 200并安排系统定时器1小时后仅删除公开副本。未运行新增隔离SQLite测试、安装、真机验证、release构建或上传GitHub；实际旧手机补齐结果尚待确认。

- 2026-10-23：按用户反馈“旧版本升级已有分类也应补齐”新增独立默认目录完成标记。DatabaseHelper.onOpen在可写库调用CategoryDefaultsSeeder.completeOnce，内部category_defaults_state/catalog_version=1与追加在同一事务提交，覆盖已为v43但仍缺目录的数据库，结构版本仍为43；保留原升级追加及全空补建。复用原追加器，不改已有分类行/排序/账单引用，同名叶子不转父类，成功后不反复恢复删除/重命名项。标记不参与财务备份；verification重置时移除。新增4项隔离SQLite测试源码并更新category-db组16项/设备总计153项；同步README/决策/入口。本轮未构建、运行测试、安装或上传，现有APK不含本修复。

- 2026-10-23：按用户要求编译包含名称右侧“不计入”标签的dev，`:app:assembleEverydayDebug --no-parallel`成功（37秒），日常APK为23851829字节，项目CardTally签名验证通过。临时APK下载HTTP 200，使用系统定时器在1小时后仅移除该公开副本；原构建产物保留。未运行测试、安装、真机验证、release构建或上传GitHub，标签实际布局尚待设备确认。

- 2026-10-23：按用户修正将共享账户选择器标签移到账户名称右侧4dp处，文案恢复“不计入”/Excluded，复用asset_excluded_badge并移除上一轮长文案资源。名称与标签使用靠左packed约束链，名称单行超长优先省略，标签保留完整内容宽度、不省略；继续按includeInTotal显隐，普通账户及无资产行隐藏。未改变适配器、各宿主选择结果契约及财务规则。本轮未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-23：按用户截图增强共享账户选择器中“不计入”的识别：不再拼接到资产名称，改为名称下独立“不计入总资产”14sp暖色标签，使用既有warning_container/warning_primary及6dp圆角，不省略并随内容增高。中英文同步，读屏描述包含状态，普通账户/无资产选项复用时显式隐藏标签。只调整展示，不改includeInTotal、统计或记账规则；本轮未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-23：按用户要求新增「我的→一周起始日」周日/周一菜单，默认周一，点选保存并同步摘要；使用cardtally_preferences/week_start_day且纳入备份白名单。LedgerPeriodHelper新增可选weekStart参数，日期选择器/日历页/统计自定义日历同步列头与网格，统计周范围、搜索本周与系统日期选择器读取同偏好；统计重新可见时按原周中点对齐新边界。不修改重复任务执行星期或已有记录。新增4项JVM测试源码，同步设计和业务决策；本轮未构建、运行测试、安装或上传，已有APK未更新。

- 2026-10-23：按用户确认让记一笔/编辑/重复记账复用默认账户分组弹层展示。抽取AssetPickerSheetFragment处理布局/搜索/分组/限高，DefaultRecordAssetPicker与RecordAssetPicker保留各自结果键和保存宿主，新增显式NoAsset展示行仅由普通收支allowNoAsset启用、仍回传ID0；转账保留排除账户及转入标志，重复记账保留原getAllAssets(pickerLedgerId)范围，记账键盘展示/关闭钩子不变。共享层不写默认偏好或账单。新增2项筛选测试源码并适配既有设备交互测试的列表/关闭入口，未增加设备用例数量。本轮未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-23：按用户补充要求为默认收支资产选择弹层添加类型分组，按资产页现有资金/信用/充值/理财/应收/应付顺序，以14sp小标题展示，无嵌套卡片。置顶只在所属组内优先且每账户仅展示一次，保留组内原排序；搜索保留非空分组，选中项定位计入标题行。扩展筛选测试源码4项，覆盖分组顺序、置顶归属/去重、搜索空组隐藏和分类映射。未改原结果键及保存回调。本轮未构建、运行测试、安装或上传，现有APK不含此次分组。

- 2026-10-23：按用户确认重做默认收支资产选择弹层。DefaultRecordAssetPickerBottomSheetFragment改用专用布局/RecyclerView，不再内嵌资产管理页；用途标题/说明、24dp顶角、按内容高度且最大窗口75%、真实银行/支付图标、静态名称和完整余额、浅灰选中底及勾选、空池/无搜索结果提示。超过5个账户显示搜索，支持账户/分类/本地化银行名过滤，保留置顶与组内排序、查询/列表恢复；首次打开定位选中项。保持当前账本可用池校验及原默认选择结果键，不新增清空选项、不改普通/重复/转账选择器。复用现有Material组件，无新增外部依赖；新增5项纯筛选JVM测试源码。本轮未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-23：按用户要求完成设置UX改动dev构建及临时下载，`:app:assembleEverydayDebug --no-parallel` 成功（54秒），日常APK与dev变体产物SHA-256一致、项目CardTally签名验证通过。随后按用户要求整理设置列表/选择页统一与语言选中恢复修复上传master；不含APK、签名材料、本机配置或临时地址。本轮不补跑构建/测试，不触发Release；设备显示、页面重建与交互仍未验证。

- 2026-10-23：按用户确认统一「我的」及选择类二级页UX。SettingsRowLayout集中绑定列表56dp最小自适应行高、16sp标题/14sp说明，当前值移到标题下方避免英文与账户名挤压，补齐行反馈及云备份/关于箭头；开关行复用原开关回调，保留禁用与统计同意流程。语言/底栏样式/记账模式统一尾侧单选及描述间距，新增小窗口可滚动容器，后两页补齐恢复后按偏好重绑，保留待提交的语言选中修复。图片数量/收支颜色共用圆角勾选菜单，点选保存更新摘要；未改账户选择器、API/云备份保存流程及财务逻辑。本轮仅静态复核，未编译、运行测试、安装或上传，已有APK未更新。

- 2026-10-22：按用户截图修复语言已切换但单选圆圈仍停留旧语言的问题：旧实现仅在onCreateView绑定选中，之后框架视图状态恢复可覆盖为旧checked值，且点击后的同步刷新仍读取异步切换前的资源语言。现点击立即展示所选项，onViewStateRestored完成后以实际资源语言重新绑定，两RadioButton关闭独立状态保存；不改语言优先级或账户数据。本轮未构建、运行测试、安装或上传，现有APK未更新。

- 2026-10-22：按用户确认修复语言优先级：应用内明确保存值优先，否则跟随系统，不保存首启默认值。MainActivity在attachBaseContext阶段应用并包装语言Context；Android13+直接通过LocaleManager设置，避免冷启动依赖尚未注册的AppCompat delegate，旧系统沿用AppCompat。设置摘要及语言页选中项读取实际资源语言；点击当前语言也保存明确选择，备份导入后同步应用语言。补齐收支颜色及图片数量7条英文资源，新增3项优先级JVM测试源码。本轮未构建、运行测试、安装或上传，冷启动/语言切换/恢复行为尚待运行验证。

- 2026-10-20：按用户要求整理并上传当前累计改动至GitHub master：dev项目签名、v43默认分类追加、资产详情记一笔预选支出账户、紧凑转账卡片、外观尾侧单选及图片数量菜单，以及相关测试/设计/决策。提交范围不含本机SDK配置、keystore配置/JKS、APK、日志、临时下载地址或登录凭据。最近dev构建成功，相关测试结果见下方各轮记录；本轮仅上传前静态检查，不补跑构建或测试，不触发手动Release工作流。FlClash底部导航仅完成调研，未纳入实现。

- 2026-10-20：按用户要求构建含外观尾侧单选样式及图片数量菜单的dev，`:app:assembleEverydayDebug --no-parallel` 成功（1分28秒）。日常APK为23369433字节，项目CardTally签名验证通过；随机路径临时下载HTTP 200，安排1小时后移除副本。未运行测试、安装、真机验证或release构建。

- 2026-10-20：按用户参考图将设置页图片数量从NumberPicker确认弹窗改为锚定选项右侧的圆角ListPopupWindow：1–9张直接列表，当前值右侧勾选，点选立即保存并更新摘要，外部点击/返回取消；保留原范围与存储键，页面销毁时清理菜单。新增菜单行及状态勾选资源，同步DESIGN。未构建、运行测试或真机验证，已有APK未更新。

- 2026-10-20：按用户要求外观页六个浅色/深色/跟随系统选项参考语言页，改为文字在左、原生状态圆圈在右，56dp最小行高及统一左右缩进。使用共享AppearanceChoice样式及带选中/禁用状态的主题色selector，保留原有RadioButton/RadioGroup ID、整行点击、跨组互斥和导入禁用逻辑，不改图片/透明度业务。扩展既有主题设备测试的尾侧指示器断言，同步DESIGN。本轮未编译、运行测试或安装，已有APK未更新。

- 2026-10-20：按用户要求编译紧凑双账户卡dev并生成1小时临时下载。`:app:assembleEverydayDebug --no-parallel` 成功（23秒），日常APK为23366773字节，apksigner验证通过、项目CardTally证书；下载地址HTTP 200。包含左图标/中名称/右余额及未选择账户简化展示。仅公开APK副本并安排到期移除，未运行测试、安装或真机验证。

- 2026-10-20：按用户新参考图进一步精简转账区为两张独立72dp最小高度账户卡，透明外容器；左侧32dp资产图标，中间16sp名称及12sp转出/转入说明，右侧16sp完整余额。未选账户只显示明确的转出/转入选择提示，隐藏图标、余额和次级文字；中间保留紧凑方向/交换操作。保留长金额换行、选择回调和垂直滚动兜底，同步设计及布局断言。本轮未编译、运行测试或真机验证，已有APK未更新。

- 2026-10-20：按用户截图修正转账布局高度与图标位置：资产图标移到名称同一行，28dp图标容器、17sp名称，14sp余额在名称下对齐；交换按钮收进转出标签顶部，移除独立中间操作栏，改为细分隔线并收紧纵向间距。保留长余额换行和极小窗口/大字体垂直滚动兜底。同步DESIGN及既有布局测试中的图标同排断言。本轮未构建、运行测试或真机测量，已有APK未更新。

- 2026-10-20：按用户要求编译转账静态账户布局dev并提供1小时临时APK链接。`:app:assembleEverydayDebug --no-parallel` 成功（51秒），日常APK为23366245字节，apksigner验证通过、使用项目CardTally证书。包含上下全宽账户行、名称下实际资产图标、静态完整余额和文字交换按钮。仅公开随机路径APK副本并安排到期移除；未构建release、运行测试、安装或真机检查，实际布局待用户确认。

- 2026-10-20：按用户确认调整转账账户展示：转出/转入改为上下全宽行，名称静态两行，名称下方显示对应资产图标和带千分位的完整当前余额；取消名称/余额跑马灯、斜向曲线及红绿下划线，改为向下箭头和带文字的交换账户按钮。图标沿用资产列表的银行/品牌/分类映射与原色保护，未选择时不再显示虚假零余额。共用录入壳通过 view_record_transfer_accounts.xml 承载，内容不足高度时垂直滚动，保留固定键盘、选择器、交换及草稿回调。同步DESIGN与现有QuickRecordLayoutTest场景，未增加设备用例数量。本轮未构建、运行测试、安装或真机验证，已有APK未更新。

- 2026-10-20：按用户要求编译dev并提供临时下载。`:app:assembleEverydayDebug --no-parallel` 成功（46秒），日常APK为23150414字节，apksigner验证通过、使用项目CardTally证书；包含资产详情「记一笔」预选本资产为支出账户及v43默认分类追加，不含尚未实施的视觉建议。仅在Web根目录随机路径公开APK副本并安排1小时后移除，项目和签名文件未公开。未运行测试、安装或真机验证，下载地址不记录到仓库。

- 2026-10-19：按用户澄清撤回此前对「记一笔→转账」的误解，仅修复资产详情「记一笔」默认支出账户应为本资产：新增 newAssetRecordInstance 只初始化支出账户，收入与转账沿用原逻辑，直接转账入口不变。入口校验当前账本可用资产；保留草稿类型记忆与重建恢复，不覆盖用户后续选择或全局默认配置。扩展现有 RecordAssetSelectionMemoryTest 场景，覆盖详情记一笔预选支出、收入/转账不受影响、类型切换及手动选择后重建，测试数量不变。本轮仅修改并静态复核，未构建、运行测试、安装或真机验证，已有APK不含本次修复。

- 2026-10-19：按用户要求串行运行新增默认分类测试与日常 Debug 编译。`:app:testDevDebugUnitTest --tests com.example.cardtally.database.CategoryDefaultsAppenderTest --no-parallel` 成功（18秒），XML核对7项全部通过、无失败/错误/跳过；随后`:app:assembleEverydayDebug --no-parallel` 成功（10秒），`app/build/outputs/apk/debug/app-debug.apk` 为23149957字节，apksigner验证通过，签名为项目CardTally证书。初次误用测试别名携带`--tests`参数在任务配置阶段失败、未启动测试，改用实际测试任务后通过。未执行全量JVM回归、SQLite设备升级测试、安装或release构建。

- 2026-10-19：按用户要求让已有分类用户也看到全部默认目录，数据库版本42→43，升级事务一次性追加缺少的默认父类/叶子，分别放在对应同级列表末尾；已有分类行、排序、账单/重复任务引用不改动。同名现有叶子不转换成父类，另建默认组保护绑定；相同默认叶子复用。新增纯 Kotlin CategoryDefaultsAppender 与7项 JVM 测试源码，同步决策/README/入口。新库仍使用177节点默认目录，升级后不按每次启动补齐删除项，保留全空自动补建。本轮未构建、运行测试或安装，先前150项通过结果不覆盖本次分类改动。

- 2026-10-19：按用户要求在 Linux 服务器串行执行业务 JVM 测试及 Debug 签名集成检查。MoneyTest 新增5项金额边界/溢出/非法表达式/非有限值/舍入测试；`:app:testEverydayUnitTest` 成功，33类150项全部通过，无失败或跳过（47秒）。新增 `scripts/verify-signing.init.gradle`，通过 `gradle -I scripts/verify-signing.init.gradle :app:verifyDebugSigning --no-parallel` 构建 dev/verification Debug 并完成12项检查（1分52秒）：实际 APK 证书分别匹配项目 JKS/本机 debug key，包名与 debuggable 属性不变。日常 APK 已更新至 `app/build/outputs/apk/debug/app-debug.apk`。未构建 release、安装、执行设备测试或验证旧手机覆盖安装；签名材料未提交。

- 2026-10-19：按用户要求，后续 dev 变体使用本机 `keystore.properties` 配置的项目签名，与 release 共用证书；Debug 属性、包名和数据隔离不变，verification 仍使用原调试签名。缺少配置时 dev Debug 回退本机默认调试签名。已同步 README；本轮未构建、测试或安装，已有 APK 未更新。旧 dev 若使用其他证书仍无法覆盖安装，不应直接卸载导致数据丢失。

- 2026-10-17：按用户要求串行编译并覆盖安装dev，包含参考蜜蜂记账的177节点默认分类目录与备份初始树识别。`:app:assembleEverydayDebug` 成功（34秒），产物 app/build/outputs/apk/debug/app-debug.apk 核对为 com.example.cardtally、0.0.4/4；通过mDNS发现并连接已配对手机，指定连接 install -r 返回 Success，保留数据。日志在仓库外 dev-default-categories-build-2026-10-17.log。已有分类不被覆盖；未运行单测/设备测试、启动页面验证、构建/安装release或推送。

- 2026-10-17：按用户要求参考蜜蜂记账二级分类目录，默认初始化改为22支出父类/101子类、14收入父类/40子类，共177节点；中文名称/分组/顺序参考固定上游提交54844964，Kotlin初始化独立实现，沿用已有Tabler图标。DefaultCategoryCatalog作为初始化与完整备份初始树识别共同源，保留旧19节点初始树识别；只影响新库与原有空分类补建，已有全局分类/账单/新账本共享契约不变，无数据库迁移。新增目录契约测试源码，同步README/入口/决策；静态核对分类/排序/图标资源及差异，未构建、运行测试、安装或推送。


- 2026-10-11：用户要求上传并触发 Release 构建。当前已发布0.0.3，本轮源码版本及工作流输入默认更新为0.0.4/4；确认GitHub POSTHOG_PROJECT_TOKEN Repository Secret名称存在（未读取值），准备在master运行现有单测→签名Release→草稿流程。当前功能代码最近dev构建和覆盖安装已成功；本轮版本修改尚未本机重建，云端结果以对应Action为准。

- 2026-10-11：按用户要求串行编译并覆盖安装最新 dev，包含底部菜单悬浮/吸附样式二级选择页及正式版统计默认开启逻辑（dev 仍不发送）。`:app:assembleEverydayDebug` 成功（21秒），镜像 APK 为 com.example.cardtally、0.0.3/3，指定已连接设备 ADB install -r 返回 Success，保留数据。日志位于仓库外 dev-navigation-style-build-2026-10-11.log。未构建/安装 release、运行测试、启动页面验证或推送。

- 2026-10-11：我的偏好设置新增底部菜单样式二级页，提供悬浮（默认）/吸附底部单选，立即保存 bottom_navigation_prefs/style 并同步摘要。吸附为横向铺满、贴内容区底部且12dp顶角/方底角的卡片，页面约束至 nav_shell 上方；仅悬浮增加滚动尾部与FAB额外避让，二级页隐藏菜单并恢复全高。共用不透明卡片 RGB、胶囊选择动效和三/四/五均分布局；恢复本页归属我的，偏好正常纳入完整/云备份。静态复核源码/资源/约束，未构建、测试、安装或推送。


- 2026-10-11：按用户要求正式版分享启动统计改为默认开启（enabled 偏好不存在时 true）；保存过的关闭状态保持，dev/verification 与缺少 Token 的构建仍禁用。设置摘要同步默认开启和关闭入口，点击摘要可查看完整上报说明；手动重新启用仍复用说明确认。同步 README/设计/决策，静态复核，未构建、测试、安装、上报或推送。

- 2026-10-11：按用户要求串行编译最新 dev，包含可选启动统计源码（dev 不上报）、菜单共享卡片 RGB 且完全不透明、四张默认图片的新顺序。`:app:assembleEverydayDebug` 成功（47秒），APK 为 com.example.cardtally、0.0.3/3，位于 app/build/outputs/apk/debug/app-debug.apk。初次无线安装因手机 IP 改变未完成；用户重新连接后停止旧安装进程并断开旧连接，指定新连接覆盖安装返回 Success，保留 dev 数据。构建日志为仓库外 dev-posthog-wallpapers-build-2026-10-11.log。未构建/安装 release、运行测试、启动应用做页面验证、上报真实统计或推送。


- 2026-10-11：新增铠甲蝴蝶结小猫为默认图片1，旧3→新2、旧2→新3、旧1→新4；四张941×1672 PNG 原样打包，WallpaperHelper 新增第四默认槽位并保持不可删除，图库编号随 defaultImageCount 自动适配。按用户要求不做旧选择/备份 ID 兼容迁移；默认/恢复/缺图回退使用新图片1。同步设计、README、入口与决策，核对资源哈希/图片尺寸/映射及差异；未构建、测试、安装或推送。


- 2026-10-11：按用户截图将浮动底部菜单改为解析当前主题 cardSurfaceColor 的 RGB，强制 alpha=255；浅色/深色/壁纸配色共享卡片基色，卡片透明度仅影响卡片。保留1dp边缘、6dp阴影、选中胶囊、布局与弹性动效；回退色改为 surface_light。仅源码/资源静态复核，未构建、安装、运行测试或推送。

- 2026-10-11：接入无 SDK 的 PostHog HTTPS 启动统计。仅有 Token 的 com.example.cardtally.release 可启用，默认关闭/原生说明确认；MainActivity.onResume 调进程级 guard，仅同意后首次进入计一次。WorkManager 联网发送、最多额外三次重试、七天丢弃，固定 UUID/时间/安装标识供服务最终去重。关闭取消任务/请求及清理安装标识，历史远端数据不删除；开关与标识排除完整/云备份。Token 仅在忽略的本机 analytics.properties，CI 读取 POSTHOG_PROJECT_TOKEN Repository Secret（尚未设置）。不创建用户档案、不启用 IP 地理分析，仍说明接收方连接 IP 可见。新增 payload JVM 用例源码并静态复核；未构建、测试、安装、上报真实事件、配置后台、推送或发布，国内联网/实际入库待验证。


- 2026-10-07：按用户要求将发布 APK 文件前缀改为 cardtally，工作流后续产出 cardtally-X.Y.Z.apk；更新解析优先新名称并兼容历史 XiaomaoJizhang 渠道名称，补充对应测试源码。仅静态复核，未构建或运行测试；已安装 0.0.3 仍使用原解析规则，后续新名称更新需要先安装包含新解析的版本。

以下按时间记录交接事实；较早条目中的页面、主题和验证状态可能已被上方新条目取代，接手时仍以当前源码为准。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含设置云备份/关于入口与两页卡片显式0dp描边。`:app:assembleEverydayDebug` 成功（8 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-borderless-cards-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证或推送。

- 2026-10-07：按截图移除设置页云备份/关于入口及云备份页/关于页共六张卡片的边缘色。MaterialCardView 显式 strokeWidth=0dp，覆盖主题默认描边；保留12dp圆角、cardSurfaceColor透明度、0dp阴影、输入下划线及交互，导航胶囊仍沿用既有独立描边。同步 DESIGN，XML/差异静态复核通过；未编译、测试、安装或推送。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含浮动菜单底部留白21dp改为8dp、FAB随共享避让整体下移13dp。`:app:assembleEverydayDebug` 成功（17 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-lower-dock-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证或推送。

- 2026-10-07：按用户参考 FlClash 下移浮动菜单与 FAB，共享 nav_shell 底部 padding 从21dp改为8dp（新增 floating_nav_shell_bottom_padding），系统导航区仍由窗口避让。菜单整体下移13dp；MainActivity 既有动态 shell 高度联动使账单新增/回顶及统计/资产新增 FAB 同步下移13dp，保留15dp基准间隔、尺寸、横向边距及动效/滚动显示规则。页面内容仍满屏，不新增日卡片空白。同步 DESIGN/入口，XML及差异静态复核通过，未编译、测试、安装或推送。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含新云备份配置默认勾选加密保存密码及 Wi-Fi 每日自动备份，已有配置保留原选择。`:app:assembleEverydayDebug` 成功（9 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-cloud-defaults-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证、连接真实云服务或推送。

- 2026-10-07：按用户要求，新 WebDAV/S3 配置默认勾选「在本机加密保存备份密码」「每日自动备份，仅 Wi-Fi」；XML 初值与未保存配置加载一致。已有配置沿用保存的密码/自动设置及当前目标，不强制覆盖用户关闭选择；只有有效配置经既有保存确认后才落盘/安排 WorkManager，页面默认勾选不发起任务。取消保存密码仍联动关闭自动备份。同步 README、DESIGN 和云备份决策，取代早期自动默认关闭规则；仅静态复核，未编译、测试、安装、连接云端或推送。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含坚果云 MOVE409 在确切目标HEAD成功时按目标已存在处理，以及路径冲突提示。`:app:assembleEverydayDebug` 成功（13 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-jianguoyun-409-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证、连接真实云服务或推送，实际兼容效果待用户再次操作确认。

- 2026-10-07：用户指定坚果云并提供 MOVE HTTP409。查阅 KeePass2Android 原始 issue3010/评论，确认存在目标时坚果云返回409的服务差异；新增严格 dav.jianguoyun.com + MOVE409 + 确切目标HEAD成功的已存在兼容，继续连接测试读回原内容比对，不删除目标或直接覆盖。其他409映射独立路径冲突提示，HTTP方法/状态保留。同步决策并静态复核资源/调用/差异；未构建、测试、安装、读取用户凭据、访问真实云端或推送，截图具体失败阶段及服务效果仍待实际确认。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含 WebDAV 随机暂存上传 + 禁止覆盖 MOVE、MKCOL 尾斜杠及失败操作/HTTP 状态提示。`:app:assembleEverydayDebug` 成功（14 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-webdav-move-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证、连接真实云服务或推送，服务兼容性仍待实际操作确认。

- 2026-10-07：针对真实 WebDAV 兼容性提示，条件创建从单一 If-None-Match PUT 改为随机暂存上传 + MOVE Destination/Overwrite:F（S3 沿用条件 PUT），连接测试继续验证已有目标拒绝且内容未改变；不使用先检查后直接覆盖的降级。MKCOL 统一尾斜杠；MOVE 失败/取消尽力清理本次暂存，断网/进程终止可能留孤立暂存。失败 UI 区分防覆盖测试未通过与 HTTP 方法不支持，显示安全的方法/状态码，便于定位。同步云备份决策，依据 RFC4918；未访问用户云凭据/远端、编译、测试、安装或推送，仅静态复核，具体服务兼容仍待实际验证。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含云备份错误分类与字段输入校验调整。`:app:assembleEverydayDebug` 成功（15 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-cloud-errors-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证、连接真实云服务或推送。

- 2026-10-07：针对云备份错误截图，修正前台错误归类：备份空间密码验证失败及服务不遵守条件创建分别使用独立异常；登录认证、404、429、重定向、405/501、远端格式问题分别提示，不再将所有 IllegalArgumentException 与完整性错误混成同一句。配置校验改为对应 EditText 原生 error/聚焦，覆盖 HTTPS、必填凭据、S3 桶/区域、目录路径段、至少 8 位备份密码及保留份数。中英文同步；未放宽 HTTPS/重定向/条件写保护，未读取设备凭据或访问用户远端。已静态复核 XML/资源/调用及差异，未编译、测试、安装或推送。截图无法区分具体异常，真实服务原因仍需用户再次操作后的具体提示确认。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含键盘弹出/收起时共享壁纸固定窗口裁切与显式 adjustResize。`:app:assembleEverydayDebug` 成功（9 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-stable-wallpaper-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证或推送，键盘背景实际效果待用户查看。

- 2026-10-07：修复系统键盘弹出后共享壁纸重裁切：原全屏 ImageView centerCrop 随内容高度缩小导致背景缩放/偏移，改为 `StableWallpaperImageView` 使用固定窗口基准的 MATRIX center-crop。Android 11+ 按 currentWindowMetrics 排除系统栏/刘海计算高度；Android 7–10 从根 IME/navigation insets 还原并在键盘可见期间保留参考高度，配置/宽度变化重算。MainActivity 显式 adjustResize，页面输入和滚动继续正常避让；壁纸加载、遮罩、预览、配色及卡片透明度不变。同步 DESIGN 和任务入口，仅静态复核，未编译、测试、安装或推送；键盘动画、旧系统及多窗口实际效果待设备验证。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev，包含云备份左右标题/输入与说明、中文名称「卡片记账 (Dev)」及底部菜单图文 2dp 间距。`:app:assembleEverydayDebug` 成功（15 秒），核对 `app/build/outputs/apk/debug/app-debug.apk` 为 `com.example.cardtally`、`0.0.3 / 3`、新应用名称；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-cloud-form-build-2026-10-07.log`。未构建或安装 release、运行测试、启动页面验证、联调云服务或推送。

- 2026-10-07：云备份配置的九个输入项改为左侧常驻标题、右侧输入，标题与 EditText 通过 labelFor 关联，最小行高 56dp、文字 16sp。WebDAV/S3 分别显示用户名/登录密码与 Access Key/Secret Key；为默认 cardtally 备份目录、至少 8 位加密密码和默认 15 份自动历史增加中英文说明，明确手动备份不自动清理。保留原字段 ID、配置保存/校验/切换及密码遮蔽，未改备份逻辑。同步 DESIGN，XML/资源及差异静态复核通过；未编译、测试、安装或推送，布局及大字体实际效果尚待设备确认。

- 2026-10-07：按用户要求中文应用名改为「卡片记账」，Debug 名称为「卡片记账 (Dev)」。同步主资源及英文环境中显示的中文品牌、AI 新会话欢迎语、更新安装权限提示、README、DESIGN、图标说明与本地 release 工作流后续草稿标题；原小猫图标、包名、版本、签名、APK 资产文件名匹配及已存聊天历史保留，不影响原发布更新兼容。修改 XML 可解析，差异检查通过；未编译、测试、安装、推送或修改既有 GitHub Release，设备名称仍为上轮安装版本。

- 2026-10-07：按用户截图收紧底部菜单图标与文字间距。`ElasticBottomNavigationView.onLayout` 将原生图标容器与标签容器按 2dp 间距整体垂直居中，消除原生顶部/底部分别锚定产生的过量空隙；位置每次布局重新按未变换坐标计算，不累计偏移。保留菜单高度、22dp 图标、12sp 字号、全项触摸区、选中胶囊及 Q 弹动效，兼容三/四/五入口。静态核对 Material 1.11 子视图 ID 并重新阅读改动，无构建、测试、安装或推送。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含账单页两个 FAB 按滚动方向/空闲 1.5 秒显示，以及回顶两屏阈值、月份切换及回顶过程隐藏和生命周期清理。串行 `:app:assembleEverydayDebug` 成功（4 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-scroll-actions-build-2026-10-07.log`，未修改 SDK、wrapper 或签名材料；未构建或安装 release、运行测试、启动页面验证或推送，实际交互待用户查看。

- 2026-10-07：实现用户确认的账单页两个 FAB 按需显示。新增视图生命周期 `LedgerFloatingActionsController`，当前月份外层列表向下/向上累计 24dp 隐藏/恢复，惯性结束后空闲 1.5 秒恢复；回顶受既有设置控制，仅超过两屏可视高度出现、低于 1.5 屏或到顶退出。月份横滑及程序回顶期间隐藏，完成恢复，手动拖动可打断回顶抑制。沿用 Material FAB 淡出/缩放，动画关闭即时切换，隐藏时禁点击及键盘/无障碍焦点；暂停/销毁移除延时任务、取消跟踪动画。原分页/滚动恢复/底栏避让不变，其他页面及导航未修改。已重新阅读源码并静态核对 Material 1.11 API 和差异；未构建、测试、安装或推送，实际交互尚待验证。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含日卡片过量留白修复和导航胶囊中性灰底/1dp 描边/单层选中底色，保留柔和阴影与 Q 弹动效。串行 `:app:assembleEverydayDebug` 成功（13 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-dock-contrast-build-2026-10-07.log`，未修改 SDK、wrapper 或签名材料；未构建或安装 release、运行测试、启动页面验证或推送，实际效果待用户查看。

- 2026-10-07：按用户确认强化菜单与账单卡片的层级区分。新增导航专用颜色别名：胶囊使用不透明 `surface_container`、选中单层使用 `surface_container_highest`、边线使用 `outline_light`；加 1dp 外描边，保留柔和 6dp 阴影和 Q 弹动效，浅深色均沿用现有中性色阶。账单卡片透明度及五项固定宽度不变，日卡片空白修复仍在工作区。静态 XML/资源与差异检查通过，未构建、测试、安装或推送，设备尚不包含本轮修改。

- 2026-10-07：修复日卡片底部过量留白根因：共享避让递归误给 `recycler_day_records` 等内容自适应的嵌套列表追加整页底栏空间。RecyclerView 避让限定为整月外层 `recycler_records`，NestedScrollView 沿用整页尾部留白；日内记录及资产内层列表不再追加。仅静态复核，未构建、测试或安装。菜单与卡片层级区分本轮给出设计建议，尚未变更颜色/描边。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含全屏内容下的悬浮菜单、三/四/五项同宽等距、透明点击波纹去双圈及紧凑图文间距，并包含列表/FAB/AI 输入区避让调整。串行 `:app:assembleEverydayDebug` 成功（11 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。日志为仓库外 `dev-overlay-dock-build-2026-10-07.log`，未修改 SDK、wrapper 或签名材料；未构建或安装 release、运行测试、启动页面验证或推送，实际效果待用户查看。

- 2026-10-07：按用户截图修正悬浮菜单布局：页面容器延伸至可用窗口底部，菜单覆盖内容，不再整块预留底部区域；三/四/五项均保持同一五项宽度、等距分布。底栏改为 60dp 最小高度、22dp 图标及 4dp 项目上下间距，原生条目背景/点击波纹透明，去掉与自绘选中底色叠加的灰色双圈，Q 弹保留。MainActivity 根据当前菜单占位调整滚动尾部、FAB 及 AI 输入主内容的底部空间，弱引用缓存初始值防止重复叠加，二级页及临时隐藏恢复。已静态核对布局/资源/宿主，无数据修改；未构建、测试、安装或推送，设备仍是上一轮悬浮菜单。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含 FlClash 截图参考的完整悬浮胶囊底栏与 Q 弹动效，无右侧开启/暂停按钮。串行 `:app:assembleEverydayDebug` 成功（17 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为 `com.example.cardtally`、`0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。本机日志为仓库外 `dev-floating-dock-build-2026-10-07.log`，SDK、wrapper、签名材料未修改。未构建或安装 release、运行测试、启动页面验证或推送；实际样式和手感待用户查看。

- 2026-10-07：按用户 FlClash 截图将整个底部菜单改为悬浮胶囊，21dp 两侧/底部留白、64dp 最小高度、4dp 内边距、6dp 柔和阴影，选中中性底色包住图标和文字，标签统一 12sp 常规字重；保留原五项入口、Q 弹动效和二级页隐藏。五项铺满可用宽度，三/四项居中收窄，透明外围露出当前画布/壁纸，内容仍在菜单占位之上，无右侧开启/暂停按钮。同步 DESIGN 和入口以覆盖原全宽无阴影规则；仅静态复核，未构建、测试、安装或推送，设备仍是上轮全宽底栏。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含底部导航胶囊弹性动效，以及此前关于页/GitHub 更新和 WebDAV/S3 云备份等工作区改动。串行 `:app:assembleEverydayDebug` 成功（50 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对包名 `com.example.cardtally`、版本 `0.0.3 / 3`；ADB `install -r` 返回 `Success`，保留 dev 数据。构建仅见既有弃用警告，本机 SDK、wrapper、签名配置未修改；日志为仓库外 `dev-elastic-cloud-build-2026-10-07.log`。本轮未构建或安装 release、运行单元/设备测试、启动页面验证、联调真实云服务或推送；Q 弹实际手感及新增功能运行行为仍待验证。

- 2026-10-07：补充 FlClash NavigationDock 弹性动效参考，新增 `ElasticBottomNavigationView`，保留原生底部导航点击、波纹、键盘与无障碍语义，选中胶囊采用连续弹簧位移和随速度拉伸/压缩，按下图标及胶囊轻微膨胀、释放回弹；连续点击保留速度，系统动画关闭时即时切换，退出清理帧回调及图标缩放。仍沿用全宽底栏，不增加拖动切换或模糊；仅静态复核，未构建、测试、安装或推送，Q 弹效果待真机查看。

- 2026-10-07：底部导航参考 FlClash 竖屏常规 Material NavigationBar，改为 80dp 最小高度、24dp 图标、始终显示 12sp 标签与 64×32dp 选中胶囊。标签选中加粗、浅深色使用语义配色，图片模式导航仍为实底；关闭横向位移以保持 3/4/5 项等宽。沿用原五个入口、显示开关及二级页隐藏逻辑，无导航或数据行为修改。已静态复核 XML 和资源，未构建、测试、安装或推送。

- 2026-10-07：新增「我的 → 云备份」及 WebDAV / S3 配置、系统密钥保护凭据、手动上传/列表/预检恢复/删除与 Wi-Fi 每日自动任务。附件按本机设备命名空间的内容 HMAC 去重，数据保持完整快照，压缩后 AES-GCM；只发布完整加密清单，无变化自动跳过。默认保留当前设备自动历史 15 份，可设 1–365，手动历史不自动删除，无引用的本设备文件才清理；dev/release 隔离。恢复确认复用已验证缓存，不重复下载。完整备份扩展 v3 ZIP 包含自选背景图库/选择，兼容 v2/旧 JSON，原合并及余额规则保留；不做跨设备实时同步或跨设备去重。添加 crypto/retention/SigV4 JVM 用例但未执行；静态资源与差异检查完成，未构建、测试、安装、真实服务联调或推送，设备尚不具备本轮新功能。

- 2026-10-07：新增「我的 → 关于」二级页及手动 GitHub 更新流程，源码默认版本改为 0.0.3 / 3。确认仓库公开且 v0.0.2 正式发布；读取最新稳定 Release，按 dev/release 匹配资产，原生确认后下载、进度与取消、SHA-256/长度/包名/版本号/签名校验，通过后由用户点击打开系统安装器及必要的安装权限设置。当前发布仅附 release APK，dev 不跨渠道更新。添加协议 JVM 用例但未执行；本轮只静态复核，未构建、测试、安装、推送或发布，设备仍是上一轮安装版本。

- 2026-10-07：按用户要求串行编译并覆盖安装 dev、release，包含三张新 PNG 默认背景及「再记」导航修复。`:app:assembleEverydayDebug` 成功（9 秒），随后 `:app:assembleEverydayRelease` 成功（48 秒），发布 Lint 通过；两包名称、包名、调试属性及三张新 PNG 资源均核对，release 签名验证通过。ADB 对 `app/build/outputs/apk/debug/app-debug.apk` 和 `app/build/outputs/apk/release/app-release.apk` 分别执行 `install -r`，均返回 `Success`，保留各自数据；本机 SDK 配置、wrapper 和签名材料未修改。本机日志为仓库外 `dev-default-wallpaper-replace-build-2026-10-07.log` / `release-default-wallpaper-replace-build-2026-10-07.log`。本轮未运行单元/设备测试或启动应用验证页面，默认图实际展示及导航交互仍待验证，未推送或创建云端 Release。

- 2026-10-07：按用户新附件顺序替换「默认图片 1、2、3」为黑西装长裤人物、猫耳眼镜办公室人物及 Q 版猫耳人物。三张均为 941×1672 PNG，原样复制到 `drawable-nodpi/appearance_wallpaper.png`、`raw/appearance_wallpaper_option_one.png` / `option_two.png`，删除原 WebP/JPEG 打包文件，资源名称及既有 default/UUID 映射不变，默认图不可删除，自选图库、配色、不透明度及当前选择 ID 保留。同步 DESIGN、外观决策及入口，静态核对附件字节一致、格式/尺寸与每个资源名唯一；无代码/偏好/数据库变化。本轮未编译、运行测试、安装或推送，设备尚未应用新默认图片。

- 2026-10-07：按用户 GitHub 上传要求整理「再记」导航修复、隔离设备回归用例及交接说明，目标 master。静态检查补齐设备清单 main-layout 12→14 项、总数 147→149 项及验证说明，按源码核对 14 组各项预期和所有测试类唯一覆盖，差异空白检查通过。沿用上一轮 dev 编译/覆盖安装成功证据，本轮未重新构建或执行测试；本次不纳入此前本地 release 工作流默认值模板修改、本机配置、签名材料、APK、日志或截图，不触发云端构建或创建新 Release。

- 2026-10-07：按用户要求编译并覆盖安装最新 dev，包含「再记」后返回页面重叠、编辑转新建的重建恢复及快速记账根页返回修复。使用现有本机 JDK 17、SDK 与 wrapper，串行执行 `:app:assembleEverydayDebug` 成功（36 秒）；产物 `app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`，名称「小猫记帐 (Dev)」。ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作；本机配置和 wrapper 未修改，日志位于仓库外 `dev-save-again-fix-build-2026-10-07.log`。本轮未运行单元/设备测试或启动应用验证页面，返回路径的真机交互仍待验证，未推送。

- 2026-10-07：修复新增记录点「再记」后返回首页时录入页叠在账单页上的导航问题。原「再记」以不入栈的 replace 替换被原返回事务管理的录入 Fragment，pop 时新实例没有移除；改为原页重置金额、备注、手续费及附件草稿，保留类型、日期、分类与分类型资产记忆，并刷新余额。编辑后「再记」清除编辑 ID、更新标题及保存动作，保存状态明确记录新建模式，重建后继续新增而非覆盖原记录；保留任务账本作用域。返回回调绑定视图生命周期；无返回栈的快速记账入口直接导航到账单，避免底部已选中账单项重选不触发导航。扩展隔离设备用例覆盖连续再记、页面重建、按钮/系统返回、跨账本编辑再记及返回后容器只剩一个页面。账单和余额写入规则不变，无数据库迁移；本轮仅修改与静态复核，未编译、运行测试、安装或推送，实际页面验证待执行。

- 2026-10-06：用户已在 GitHub master 提交 release 工作流（`25fb706`），使用 `0.0.2 / versionCode 2` 手动触发运行 `37490346288`。读取失败日志确认 Debug 源码与测试编译完成，129 项 JVM 测试中 2 项失败：`AgentSessionTitleHelperTest` 的固定日期断言隐含 Asia/Shanghai、云端 UTC 跨日；`AssetTypeIconCatalogTest` 仍期待已替换的旧品牌图标。会话标题 helper 增加可传入时区，默认仍按设备本地时区、每次独立格式化；日期测试显式指定时区并覆盖同一时刻 UTC/上海不同日期及跨年午夜边界，资产测试同步当前七款独立品牌图标资源。已同步远端工作流提交并保留此前本地模板修改，静态复核本次源码、测试、资源引用和差异；本轮未重新构建或运行测试、修改 Secrets 或触发 Actions。失败运行尚未进入签名还原、release 打包和 Release 创建；修复后的云端运行与设备页面验证仍待完成。

- 2026-10-06：用户明确 GitHub 首次发布从 `0.0.1 / versionCode 1` 开始，下次为 `0.0.2 / 2`。本地 release 工作流默认值与提示同步修改，内部版本号校验范围由 2–2100000000 改为 1–2100000000；此前最低 2 是工作流人为限制，不是 GitHub 首次发布要求。后续发布仍需手动填写递增版本号，未增加自动递增；本轮仅修改与静态复核，尚未同步用户已在 GitHub 网页提交的工作流，未运行构建或测试、推送或触发 Actions。

- 2026-10-06：为用户在 GitHub 编辑器配置云端发布准备 `.github/workflows/release.yml`，仅手动触发并限制 master，输入 X.Y.Z 版本名称和递增 versionCode。Ubuntu 24.04 / JDK 17 / Gradle 8.13 / SDK 34，因 wrapper JAR 未跟踪而直接由官方 Gradle Action 安装 Gradle；版本和 SDK 路径只修改云端工作副本，不回写源码。串行运行 Debug JVM 单测后，通过四个 Android 签名 Secrets 临时还原签名文件，构建 release，核对签名有效性、包名、版本及非调试属性，附 APK 和 SHA-256 创建 Release 草稿，最终清理签名文件；三项 Action 固定已核对的提交 SHA，禁用构建缓存。已阅读工作流并静态核对 shell / 内嵌 Python 语法与 Gradle 字段，本轮未运行构建或测试、读取或上传签名密钥、推送文件、触发 Actions 或创建实际 Release；云端首次运行及用户页面验证仍待完成。

- 2026-10-05：README 改为 GitHub 首页结构，突出小猫记帐介绍、功能概览、导航和 dev 快速开始，使用指南、备份、签名发布及验证说明折叠展示；补充 macOS / Linux 首次执行 wrapper 的权限设置。按用户上传要求整理本轮 README、应用名称与图标、AI 欢迎语及相关文档，静态复核改动文件、7 个 XML、README 本地链接及图标原图一致性，差异空白检查通过；未纳入本机配置、签名材料、APK、日志或财务数据。本轮未重新构建、运行测试或安装，AI 欢迎语仍仅有静态复核证据。

- 2026-10-05：修正 AI 助手固定欢迎语，移除“已接入 MiniMax”及固定 Provider 描述，中英文改为小猫记帐 AI 助手、财务交流、开启账单操作后可请求当前账本查增改删，以及写入前核对确认。空会话新增欢迎语沿用原持久化入口；已存旧欢迎语在读取当前会话和会话预览时，只对首条、非错误/非工具本地消息、无思考且全文匹配两种旧欢迎语的 assistant 消息替换内存内容，保留消息 ID、时间及数据库历史，其他用户/模型回复不变。无数据库迁移、真实 API 请求或工具权限调整；本轮仅修改及静态复核，未编译、运行测试或安装。

- 2026-10-05：按用户要求串行编译并覆盖安装 dev、release，包含圆脸小猫应用图标及“小猫记帐”名称。首轮 dev 构建成功但包信息核对发现 debug 专用 app_name 覆盖主资源，已补改中英文 debug 名为“小猫记帐 (Dev)”以保留安装区分。最终 `:app:assembleEverydayDebug` 成功（19 秒），`app-debug.apk` 包名为 `com.example.cardtally`、可调试，中英文名称及自适应图标核对通过，ADB `install -r` 返回 `Success`。随后 `:app:assembleEverydayRelease` 成功（68 秒），发布 Lint 通过，`app-release.apk` 包名为 `com.example.cardtally.release`、不可调试，中英文名为“小猫记帐”；发布资源经过路径优化，已按 APK 实际路径核对 adaptive-icon 前/背景结构，签名与保存的发布密钥一致，ADB `install -r` 返回 `Success`。两套数据保留，临时 SDK 配置按本轮执行前字节恢复、wrapper 清理；仓库外日志为 `dev-cat-brand-build-2026-10-05.log` / `release-cat-brand-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用检查页面，桌面显示实际效果尚待用户查看。

- 2026-10-05：按用户要求将选定的圆脸小猫抱账本图标（`cardtally-app-icon-v6-round-cat.png`）用于应用，并将中英文 `app_name` / `app_name_en` 统一为“小猫记帐”。原 PNG 按原始字节复制到 drawable-nodpi，移除五套旧密度图标；Android 7 使用同名 mipmap-anydpi 位图入口，Android 8+ 使用白底自适应图标与四边 13% 前景内缩，Manifest 普通/圆形图标均沿用该入口。包名、签名、数据库及偏好不变。同步 README、DESIGN 与图标来源说明。本轮仅修改与静态复核，未编译、运行测试或安装；手机尚未应用新名称和图标。

- 2026-10-05：按用户要求编译并覆盖安装 master 当前提交 `190c515` 的最新 release，包含近期累计修改及分类操作区裁切、切换栏样式。串行执行 `:app:assembleEverydayRelease` 成功（78 秒），发布 Lint 通过；`app/build/outputs/apk/release/app-release.apk` 签名与保存的发布密钥一致，包名为 `com.example.cardtally.release`，不可调试。ADB `install -r` 返回 `Success`，保留 release 数据，dev 未操作。本轮临时 SDK 配置按执行前原始字节恢复，wrapper 副本清理，本机日志为 `release-master-build-2026-10-05.log`；未运行单元/设备测试或启动应用检查页面。此前已将六个提交快进合入并推送 master，main 也已创建但保留原 master 默认分支；本条为安装交接事实，尚未提交上传。

- 2026-10-05：按用户要求进行 GitHub 上传前静态检查。移除 174 个仅换行格式变化的差异，其余文件按原行尾格式保留内容；变更前副本保存在仓库外。待提交范围包含近期累计代码、资源、决策和交接改动，190 个新增/修改 XML 可解析，差异空白检查通过；源码与设备分组清单均为 14 组 / 147 项，修正文档残留 142 项及数据库版本注释。未发现真实凭据、私有设备地址或数据文件，签名材料、local.properties、APK/日志及截图不纳入提交；默认背景图片为用户指定打包资源。已静态核对 AI 写入仅走最终原生确认、过期/重复执行防护和备份先验签再解密入口。沿用上一轮 dev 编译/覆盖安装成功证据，本轮未重跑构建或测试，静态检查不替代运行回归。GitHub HTTPS 登录已完成，上传目标为现有 `codex/consolidate-existing-work` 分支，保留已有 5 个本地提交，不自动合并主分支。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含分类编辑/删除操作区遮挡裁切及支出/收入切换栏透明度、文字与短横线样式调整。串行执行 `:app:assembleEverydayDebug` 成功（38 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-category-appearance-build-2026-10-05.log`。构建仅有既有 API/Gradle 弃用警告，无编译错误；本轮未运行单元/设备测试或启动应用验证页面，滑动遮挡、复用及切换栏实际效果仍待页面验证。

- 2026-10-05：按用户统计页参考统一分类管理支出/收入样式。移除 TabLayout 标签的实底 `bg_category_tab_white`，只保留父卡片 `cardSurfaceColor`，透明度沿用当前设置；自定义居中 16sp 标签，选中主文字色加粗、未选中统计页同一 muted 色，28dp × 2dp 主文字色短横线用原生 180ms 动画过渡。保持原生 TabLayout、48dp 点击高度、分类加载与切换逻辑，视图重建同步 currentType；未增加横滑或 ViewPager2。同步 DESIGN、决策和入口，无偏好/数据库迁移。本轮仅修改与静态复核，未编译、运行测试或安装，手机 dev 尚不包含此前操作区遮挡及本次切换栏样式修改。

- 2026-10-05：修复用户截图所示分类管理编辑/删除图标透过半透明卡片可见的问题。`item_category.xml` 操作层初始 INVISIBLE；`CategoryAdapter` 开启共享 `SwipeToEditDeleteHelper.clipCoveredActions`，拖动/吸附及尺寸变化按前卡片右边界裁切操作区，仅显示露出部分，收起时隐藏。绑定/回收释放旧 helper 并取消动画、长按、布局监听，恢复闭合；其他宿主裁切默认关闭，已静态核对归档资产调用。保留分类卡片不透明度及编辑/删除回调与滑动阈值，同步 DESIGN、决策和入口，无偏好/数据库迁移。本轮仅修改与静态复核，未编译、运行测试或安装，手机 dev 尚不包含此修复。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含三张「默认图片 1、2、3」固定陈列、不可删除及直接使用打包资源的规则。串行执行 `:app:assembleEverydayDebug` 成功（26 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-default-wallpapers-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用验证页面，三张默认图展示、切换和旧选择恢复的实际效果仍待页面验证。

- 2026-10-05：按用户要求将三张提供的图片统一为「默认图片 1、2、3」，固定顺序和既有 ID，全部隐藏/禁用 × 且删除存储入口在写入前拒绝默认 ID；只有导入及 legacy 自选图可删。三张默认图直接从打包资源列出/采样解码（关闭密度缩放），不再依赖私有 JPG/seed 标记；旧副本/标记不主动删除，之前删除过的两张备选图重新可用，既有有效选择 ID 保留。自选图从图片 1 编号，恢复默认/删除当前自选图仍选择默认图片 1。同步中英文、DESIGN、决策和入口；无偏好/数据库迁移。本轮仅修改与静态复核，未编译、运行测试或安装，手机 dev 尚不包含此次默认图规则。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含图库 × 按钮缩至 24dp 圆形底色 / 16dp 图标并靠近右上角的调整。串行执行 `:app:assembleEverydayDebug` 成功（19 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-wallpaper-delete-size-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用验证页面，按钮实际视觉效果仍待页面验证。

- 2026-10-05：按用户截图缩小图库 × 并靠近缩略图右上角。圆形底色 32dp→24dp，图标容器 20dp→16dp，距顶部/尾侧 4dp，48dp 独立触区不变；背景与波纹遮罩定位同步，逻辑方向支持尾侧对齐。仅修改 `item_wallpaper_image.xml` 与 `bg_wallpaper_delete.xml` 及设计/交接说明，删除规则和图库数据不变。本轮仅静态复核，未编译、测试或安装，手机 dev 尚不包含此次尺寸/位置调整。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含图库 × 删除按钮和两张随应用提供的备选 JPEG 及一次初始化/删除不再出现逻辑。串行执行 `:app:assembleEverydayDebug` 成功（46 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-wallpaper-options-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用验证页面，两图展示/切换及当前/非当前图片删除的实际效果仍待运行验证。

- 2026-10-05：将用户提供的两张 JPEG 原样保存到 `res/raw/appearance_wallpaper_option_one.jpg` / `option_two.jpg`，作为图库备选。首次读取图库后台按稳定 UUID 复制 JPG 到私有图库并原子写入每图 seed 标记，默认图后陈列两项，保留当前背景、配色与不透明度；复用选择、缩略图和 × 删除，删除仅移除本机副本并保留初始化标记，重进/覆盖升级不重新出现。无新主题偏好/依赖/权限/数据库迁移，图库和标记不纳入财务备份。仅修改及静态复核，未编译、运行测试或安装，手机 dev 尚不包含删除入口及两张备选图。

- 2026-10-05：图库自选缩略图（含旧 legacy）右上角新增 × 删除，默认图隐藏且存储层拒绝删除默认 ID。按钮独立回调、48dp 触区、浅深实底圆形背景和辅助功能说明，复用绑定时重置显示与禁用状态；删除与其他外观操作后台串行，当前图先原子选默认再删文件，失败尝试恢复原选择。成功刷新时保留原背景模式/配色/不透明度及滚动恢复，不误启用图片模式，缓存丢弃已删条目引用。无新权限/依赖/偏好/迁移；本轮仅修改及静态复核，未编译、运行测试或安装，手机 dev 尚不包含删除入口。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含外观页纵向滚动位置恢复、图库异步加载后横向位置恢复及两侧固定 16dp 边距。串行执行 `:app:assembleEverydayDebug` 成功（38 秒），APK `app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-appearance-scroll-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用验证页面，滑杆应用后位置及图库边距的实际表现仍待运行验证。

- 2026-10-05：修复外观页调节不透明度后跳到页首及图库贴边。外层 NestedScrollView 添加稳定 `scroll_appearance` ID，随原有 Activity 重建保存/恢复纵向位置；图库用两侧 16dp 外边距限定视口，移除可穿透留白的 clipToPadding=false 和 padding。图库适配器 PREVENT_WHEN_EMPTY 等后台加载条目后恢复横向位置，重建时不再主动跳到选中图，首次进入仍定位当前选择。不改变主题、不透明度数值或图片库保存规则，无新增偏好。本轮仅修改与静态复核，未编译、运行测试或安装，手机 dev 尚不包含该修复。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含本机背景图片库和账单日期组卡片不透明度叠加修复。串行执行 `:app:assembleEverydayDebug` 成功（44 秒），`app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-wallpaper-library-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用验证页面，多图导入/切换和透明度实际效果尚待运行验证。

- 2026-10-05：外观页增加本机背景图片库。添加图片不再覆盖旧图，保存为私有 UUID WebP 条目，经过校验的本地选择标记原子更新；原单图文件作为 legacy 保留，无标记时继续使用。默认/旧图/导入图以横向缩略图陈列，当前图显示边框与文字标记，点击切换；恢复默认只切换，不清空图库。保持当前配色与不透明度；缩略图后台按需有界解码、4MiB 缓存、复用取消旧任务及核对绑定 ID，离开页面关闭任务与线程。沿用输入/采样/方向处理限制，无新权限、依赖、主题偏好键或数据库迁移；图库及选择仍不纳入财务备份。本轮仅修改及静态复核，未编译、运行测试或安装，已安装 dev 尚不包含图库及前条不透明度叠加修复。

- 2026-10-05：修复用户截图所示月统计与账单组不透明度差异。源码确认日期组外层 MaterialCardView 与内部 RecordViewHolder 均绘制 `cardSurfaceColor`，半透明重复叠加。共享条目绑定新增默认 false 的 `parentProvidesBackground`，仅 `LedgerDateGroupAdapter` 日内条目传 true，普通条目背景改透明，父卡片唯一绘底并显式透明前景；独立列表仍自行绘底，选中高亮不变，每次绑定重置避免复用串用。无偏好/数据库/业务规则变动，同步 DESIGN、决策和任务入口。本轮仅修改与静态复核，未编译、运行测试或安装。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含纯色/图片两张外观卡片、图片配色跟随系统以及当前不透明度应用顺序和切换保持调整。串行执行 `:app:assembleEverydayDebug` 成功（37 秒），`app/build/outputs/apk/debug/app-debug.apk` 确认为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-appearance-cards-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用检查页面，外观布局、系统配色响应与切换不透明度尚待运行验证。

- 2026-10-05：按用户截图重整外观页为纯色背景、图片背景两张 12dp 卡片，各包含浅色/深色/跟随系统，六项全页互斥，点击图片任一项直接启用；图片预览为 180dp 圆角居中裁切，图片按钮并排，保留说明与滑杆。图片 `wallpaper_palette` 增加系统值 2，复用备份键，无迁移。用户报告切换不透明度问题：原先单一 `card_opacity` 并无按配色记忆，但主题覆盖在 `super.onCreate` 前可能被夜间模式基础样式重应用覆盖；改为其后/布局前覆盖，并在所有背景或配色切换前保存滑杆当前值，图片三配色共享当前数值。恢复视图时禁止选择回调写入，再按偏好同步；导入中六项禁用，非图片时滑杆禁用。扩展既有设备主题用例源码验证 30%/55% 切换及跟随系统持久恢复和 alpha，补充 JVM 映射源码，未增加设备用例；同步 README、DESIGN、决策和入口。本轮仅静态复核，未编译、运行测试或安装。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含自选背景图片及图片背景浅色/深色配色。串行 `:app:assembleEverydayDebug` 构建成功（44 秒），产物 `app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据。临时 SDK 配置恢复、wrapper 副本清理，本机日志为 `dev-wallpaper-palette-build-2026-10-05.log`；本轮未运行单元/设备测试或启动应用检查页面，图片导入及浅深切换效果尚待运行验证。

- 2026-10-05：图片背景外观新增独立浅色/深色配色选择，`theme_prefs/wallpaper_palette` 保存 0/1，缺失/非法类型/非法值回退深色，沿用旧图片模式值 3。MainActivity 根据图片配色应用夜间模式；图片样式继承基础主题系统栏，卡片覆盖引用浅色白/深色深灰颜色，遮罩同步浅/深；图片及卡片不透明度不重置。外观页非图片模式或导入期间禁用配色项，我的页摘要显示图片背景配色。完整备份白名单与旧整数导入支持新键，无数据库迁移；自选文件不备份的限制保持。扩展既有主题设备用例源码检查图片浅深切换/重建/卡片颜色，同步 README、DESIGN、决策和入口。本轮仅静态复核，未构建、运行测试或安装。

- 2026-10-05：按用户要求支持选择本机图片作为背景。外观页新增选择/恢复默认按钮和当前图片预览，通过系统 `OpenDocument(image/*)` 取图，无全相册权限和持久外部 URI。`WallpaperHelper` 在后台限流复制（32MB）、采样解码至约 1600px、处理可读取 EXIF 方向并压缩 WebP，同目录原子替换私有文件；失败/取消保留旧背景，临时文件清理。导入期间禁用外观控件，离开页面取消任务；成功后自动启用图片模式并重建，不重置卡片不透明度。Activity 与预览共用绑定/弱缓存，缺图或坏图回退内置图，可恢复默认。无新依赖、数据库迁移或偏好键；自选背景文件尚未纳入备份，文档已说明恢复缺图时回退默认。同步设计/决策/README/任务入口；本轮仅静态复核，未构建、运行测试或安装。

- 2026-10-05：按用户要求编译并覆盖安装包含卡片透明度和不透明度滑杆的最新 dev。串行执行 `:app:assembleEverydayDebug` 成功（47 秒），产物 `app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-card-opacity-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用检查页面，滑杆松手应用、备份恢复与真机透明度效果尚未进行运行验证。

- 2026-10-05：用户在卡片透明度调整过程中进一步要求可调节，已在外观页加入「卡片不透明度」Slider 与百分比，0–100%、5% 步长、默认 80%，仅图片模式启用。拖动保存整数偏好 `theme_prefs/card_opacity`，松手重建应用；键盘/TalkBack 调整短暂停顿后应用，销毁页面取消回调。`ThemeHelper` 归一数值及异常类型，Activity 加载布局前应用单一颜色属性覆盖，XML/底图/运行时卡片一致；不改变文字、图标与金额 alpha。完整备份白名单及旧格式整数恢复支持新键，无数据库迁移。与前条卡片透明度改动一起交付；本轮仅静态复核，未构建、运行测试或安装，手机 dev 尚不包含这些调整。

- 2026-10-05：按用户截图为图片背景模式的中性页面卡片增加约 20% 透明度。新增 `cardSurfaceColor`：默认引用原 `surface_light`，图片模式为 `#CC1D2024`；XML 卡片、共享圆角底图及运行时账单/银行/账本/分类/归档组卡片复用属性。文字、金额和图标不改变 alpha；清理统计内层、分类内层与资产普通行的重复底色，避免遮图或叠加变暗。资产选择高亮保持实底，每次绑定重置普通行透明；归档滑动行仍用实底遮住后方操作按钮。模态容器、导航、输入与图片遮罩保持原值，其他外观视觉沿用原配色。同步 README、设计、决策及入口；本轮仅静态复核，未构建、运行测试或安装，手机 dev 尚不包含该透明度调整。

- 2026-10-05：按用户要求编译并覆盖安装最新 dev，包含独立外观页、图片背景外观和账户详情转账入口。串行执行 `:app:assembleEverydayDebug` 成功（45 秒），产物 `app/build/outputs/apk/debug/app-debug.apk` 核对为可调试的 `com.example.cardtally`；ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-wallpaper-transfer-build-2026-10-05.log`。本轮未运行单元/设备测试或启动应用检查页面，实际图片效果、主题切换及账户转账交互仍待运行验证。

- 2026-10-05：按用户提供的图片新增第四项「图片背景」外观，模式值为 3，默认浅色和原三项保持；独立外观页含单选、原图预览和裁切说明，我的页摘要同步。用户附件实际为 WebP，按原始字节保存到 `drawable-nodpi/appearance_wallpaper.webp`；Activity 仅在该模式加载全屏图片，居中裁切并叠加中性深色遮罩。页面及月份页画布统一使用 `pageBackgroundColor`，图片模式透明，其他模式沿用原底色；深色卡片、弹层、抽屉、输入和导航保持实底。模式切换统一保存后重建，由 Activity 应用配色/样式，解决深色与图片同属 night mode 时不触发更新的问题；原返回栈和状态恢复继续复用。无新偏好键或数据库迁移，原备份整数契约兼容。同步设计/决策/README/入口，扩展既有主题测试源码，设备用例数不变；本轮仅静态复核，未构建、运行测试或安装。

- 2026-10-05：账户详情页「转账」接入既有 `AddRecordFragment`，通过初始 `RecordFormState` 和账本参数直接打开转账类型，以当前账户 ID 预选转出方，转入方为空、日期为当天，状态沿用原草稿恢复机制。入口核对当前账本资产池中的未归档资产，不按所有权限制共享资产记账；无效账户提示返回资产页选择，不按名称猜测。保存继续使用原转账校验和 SQLite 事务（转出扣金额加手续费、转入加金额），返回账户详情重新读取余额、名称/类型与流水。无数据库迁移；同步 README 与任务入口。本轮仅修改和静态复核，未构建、运行测试或安装。

- 2026-10-05：按用户要求将「我的 → 外观」从单选弹窗改为独立二级页。新增 `AppearanceSettingsFragment` 与 XML，复用二级返回栏、现有主题卡片/文字资源及三项单选，立即通过原 `ThemeHelper` 保存并应用。选项区域可滚动，二级页自动隐藏底部导航；`MainActivity` 重建恢复时将外观页归属到「我的」，返回后恢复正确导航和最新模式摘要。原主题偏好值、默认浅色和跟随系统规则保持不变，无新数据库迁移。扩展既有主题设备测试源码覆盖入口、三项状态、主题/页面重建与返回导航，不新增设备用例；本轮仅静态复核，未构建、运行测试或安装。

- 2026-10-04：按用户要求编译并覆盖安装最新 release，包含 AI 多工具调用兼容修复及“不选择”资产卡片调整。串行执行 `:app:assembleEverydayRelease` 成功（56 秒），发布 Lint 通过；产物 `app/build/outputs/apk/release/app-release.apk` 签名与项目保存的密钥一致，包名为 `com.example.cardtally.release` 且不可调试。ADB `install -r` 返回 `Success`，保留 release 数据，dev 未操作。签名配置及密钥继续被 Git 忽略且未上传，临时 SDK 配置已恢复、wrapper 副本已清理；本机日志为 `release-ai-multicall-build-2026-10-04.log`。本轮未运行单元/设备测试或启动应用，真实 AI 工具流程仍待用户实际重试。

- 2026-10-04：按用户要求编译并覆盖安装包含 AI 多工具调用兼容修复的最新 dev。`:app:assembleEverydayDebug` 串行构建成功（11 秒）；核对产物 `app/build/outputs/apk/debug/app-debug.apk` 为可调试的 `com.example.cardtally`，ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作。临时 SDK 配置已恢复、wrapper 副本已清理，本机日志为 `dev-ai-multicall-build-2026-10-04.log`。本轮未运行单元/设备测试、未启动应用或调用真实服务，多查询后单条写入确认的实际交互仍待验证。

- 2026-10-04：用户新截图确认 AI 账单请求因模型返回多个工具调用被旧单调用限制拒绝。已修正协议及控制器：每响应支持最多 8 个已注册且 ID 唯一的调用，多个查询先完整校验参数，再依次按现有作用域/事务/审计执行；一次追加完整 assistant 调用数组及各 ID 对应结果后继续请求。混合或多个写入不执行、不产生预览，只返回未执行回执并自动要求模型单独重提一条完整写入；原生最终确认、每轮最多成功写入一条、成功后无追加写入保持不变。每轮模型请求及总工具调用均最多 12 次，超限停止；无新数据库迁移。更新决策、README 和协议/客户端测试源码，设备用例数保持 147；本轮仅静态复核，未构建、运行测试、安装或调用真实服务，已安装 dev 尚不包含该兼容修复。

- 2026-10-04：按用户要求编译并覆盖安装最新 dev，包含“不选择”资产卡片位置/样式及 AI 工具错误分类提示。串行执行 `:app:assembleEverydayDebug`，构建成功（30 秒）；核对 APK 为可调试的 `com.example.cardtally`，产物为 `app/build/outputs/apk/debug/app-debug.apk`。ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作。临时 `local.properties` 已恢复，wrapper 临时副本已清理；本机日志为 `dev-picker-diagnostics-build-2026-10-04.log`。本轮未运行单元/设备测试、未启动应用做页面验证或调用真实 AI 服务；原截图所示 AI 失败的确切分类仍待实际重试确认。

- 2026-10-04：按用户截图调整资产选择器“不选择”样式与位置。移除底部弹层壳内的独立按钮，改在 `AssetFragment` 滚动内容中、页面标题之后及首个资产分类之前显示无分类标题的单行卡片；复用 `item_asset` 与现有分组卡片圆角、底色和内边距，不显示类型或余额，空选择时显示选中底色与勾选标记。新增默认关闭的子页面参数与清空回调，普通收支继续回传原 `NO_ASSET_ID`，转账、重复记账和默认资产宿主保持不提供入口。保留既有条目操作 ID，现有交互测试仍通过该 ID 点击条目；本轮仅静态复核，未构建、运行测试或安装，手机 dev 尚不包含此次样式调整。

- 2026-10-04：排查 AI 账单工具“可能不支持”提示。源码确认原控制器将 HTTP 请求拒绝和所有工具响应解析失败合并提示，多调用响应也进入同一提示；截图不能证明实际属于哪一类，更不能直接认定所选模型不支持工具调用。已拆分安全错误分类：保留 HTTP 拒绝状态码，区分多调用、未注册工具、参数格式、空回复和响应结构异常，不输出或保存 Provider 原始错误内容。维持每响应一个调用及最终写入确认策略；补充协议/客户端测试源码，仅静态复核，未构建、运行测试、安装或请求真实服务。手机已安装的 dev 尚不包含此次错误提示调整。

- 2026-10-04：按用户要求构建并覆盖安装最新 dev，包含 AI 仅最终写入确认及收支资产“不选择”改动。首次构建发现按钮误用 `app:checkable` 导致资源链接失败，按 Material 1.11.0 资源定义改为 `android:checkable`；串行重建 `:app:assembleEverydayDebug` 成功（18 秒）。包名为 `com.example.cardtally`，产物 `app/build/outputs/apk/debug/app-debug.apk`，ADB 覆盖安装返回 `Success`，保留 dev 数据，release 未操作。临时 SDK 配置已恢复，wrapper 临时副本已清理；构建日志在本机工具链目录 `dev-optional-asset-build-2026-10-04*.log`。本轮未运行单元/设备测试、未启动应用或调用真实 AI 接口，确认流程及无资产录入尚未进行运行验证。

- 2026-10-04：按用户要求为新增/编辑收支账单增加“不选择”资产。共用资产弹层增加受 `allowNoAsset` 控制的置顶入口，默认不启用，普通收支开启后回传清空标记，宿主保存空资产 ID/名称并保留类型记忆、重建和再记状态；既有默认资产偏好仍生效，编辑保留原值。转账及重复记账/默认资产设置宿主不启用清空入口。AI 工具同步允许收支创建省略/null 资产，修改省略保留、null 清空，最终预览显示无资产及余额影响；转账仍要求两账户。现有表和余额事务已支持空值，无新迁移。修改相关测试源码，设备总数保持 147；本轮仅实施和静态复核，未构建、运行测试、安装或调用真实 AI 接口。决策见 `docs/requirements/decisions/2026-10-04-optional-record-assets.md`。

- 2026-10-04：按用户进一步要求，AI 账单工具改为仅最终写入确认。开启工具后，查询、读取账户/叶子分类选项及同页上下文复用自动进行，取消逐查询及跨轮授权弹窗；信息缺失在聊天中询问。完整写入建议直接打开预览，一次原生确认执行一条新增/修改/删除；成功后本轮只提供只读工具，控制器同时拒绝追加写入。自动查询保留日志但不记录原生确认时间，原有作用域、过期、快照和防重复执行保护保留；无新数据库迁移。同步开关/确认文案、业务决策和测试源码（设备总数仍 147）；本轮仅实施及静态复核，未构建、运行测试、调用真实模型或安装，上一条 dev 安装尚不包含此次调整。

- 2026-10-04：按用户要求编译并覆盖安装包含 API 模型发现和 AI 账单工具的 dev。`:app:assembleEverydayDebug` 构建成功（1 分 36 秒），包名核对为 `com.example.cardtally`，产物 `app/build/outputs/apk/debug/app-debug.apk`；ADB `install -r` 返回 `Success`，保留 dev 数据，release 未操作。构建临时使用本机 JDK 17 与 Android SDK，仓库 wrapper 的 CRLF 通过临时副本处理，原文件未改写，`local.properties` 已恢复。本轮未运行单元/设备测试、未启动应用或调用真实 AI 接口；v42 升级、确认交互及工具实际调用尚未运行验证。构建日志保存在本机工具链目录 `dev-ai-record-build-2026-10-04.log`。

- 2026-10-04：按用户新要求加入可选 AI 账单增删改查。API 配置增加默认关闭的账单工具开关与本机操作日志查看/清除；工具模式使用 OpenAI Chat Completions function calling 非流式请求，普通聊天保留原流式实现。注册工具为账户/叶子分类选项、账单分页查询/单条读取，以及单条新增、修改、删除（含转账账单）；限定发起时当前账本，模型未知字段、多调用、SQL或普通文本均不执行。每次通过原生卡片与确认页核对预览，确认同时逐请求授权结果/本轮工具上下文外发；跨轮沿用上下文也重新授权，退出页面丢弃内存上下文与待确认操作。写入前核对 5 分钟有效期、快照指纹、当前账本/会话/API 配置，复用原记录事务与余额/手续费规则，操作身份只可消费一次。SQLite v42 增加聊天 `local_only` 字段与 `ai_record_audit` 表，旧日常数据仅增量升级；工具消息可本地持久化/备份，普通聊天双层过滤防止自动重发；日志不随完整备份导出。原生回执先显示，后续模型失败不重复写入。新增协议/参数 JVM 测试及 5 项隔离数据测试源码，设备分组预期 147 项；本轮只做修改和静态复核，未编译、运行测试、调用真实模型接口或安装，数据库迁移和确认交互尚无运行验证。详细范围及验证清单见 `docs/requirements/decisions/2026-10-04-ai-record-tools.md`。

- 2026-10-04：按用户要求，API 配置调整为“服务 URL → API Key → 测试并获取模型 → 下拉选择 → 保存”。新配置 URL/模型为空；保存过的有效配置（包括旧版仅存 Key 时依赖的 MiniMax 默认值）保持兼容。支持 OpenAI 兼容基础地址与标准完整对话地址，模型发现使用同一服务的 GET models 接口和 Bearer Key，不发送聊天或财务数据；获取成功不代表所有模型均有对话权限。URL/Key 改变清空本页模型选择并取消旧请求，页面销毁取消请求；加入鉴权、超时、空列表及不支持接口提示。三项配置一次写入，新增显式配置偏好已纳入完整备份类型白名单，无数据库迁移。新增 URL/模型响应 JVM 测试源码，更新配置缺省及既有设备测试源码，设备用例数量保持不变；本轮仅修改和静态复核，未编译、运行测试、调用真实模型接口或安装。决策见 `docs/requirements/decisions/2026-10-04-api-model-discovery.md`。

- 2026-10-03：按用户要求编译并覆盖安装最新 release，包含深色适配及账单/统计 ViewPager2 改动、统计页闪退修复与 16dp 翻页间距。`:app:assembleEverydayRelease` 构建成功（1 分 24 秒）；APK 签名与项目保存的密钥一致，包名 `com.example.cardtally.release`、不可调试，ADB 安装返回 `Success`，保留 release 数据；未运行测试或启动应用做页面验证，`local.properties` 已恢复，签名材料继续保持忽略且未上传。

- 2026-10-03：按用户要求重新编译并覆盖安装包含另一会话统计页间距改动的 dev；`:app:assembleEverydayDebug` 构建成功（19 秒），ADB 安装返回 `Success`，保留 dev 数据；未运行额外测试或真机页面检查，`local.properties` 已恢复。

- 2026-10-03：统计支出／收入翻页增加 16dp 页间距，使用 ViewPager2 MarginPageTransformer 和共享 spacing_l 资源，让滑动中的图表与排行榜卡片分开；停稳后页面宽度与对齐保持原状。本轮仅静态复核，未构建、测试或安装。

- 2026-10-03：按用户要求编译并覆盖安装统计页闪退修复后的 dev；`:app:assembleEverydayDebug` 构建成功（23 秒），ADB 安装返回 `Success`，保留 dev 数据；未运行测试或启动统计页做运行验证，`local.properties` 已恢复。

- 2026-10-03：修复进入统计页闪退。崩溃日志为 `Pages must fill the whole ViewPager2 (use match_parent)`；两页预先以 null 父容器 inflate，未生成 LayoutParams，附加时被默认参数覆盖。页面适配器创建 ViewHolder 时显式设置 RecyclerView.LayoutParams，宽高均 MATCH_PARENT；已有统计翻页设备测试补充附加页尺寸断言。仅读取已有崩溃日志并静态复核，本轮未构建、运行测试或安装。

- 2026-10-03：按用户要求编译并覆盖安装统计 ViewPager2 与指示线过渡改动后的 dev；`:app:assembleEverydayDebug` 构建成功（39 秒），ADB 安装返回 `Success`，保留 dev 数据；未操作 release，未运行测试或真机页面验证，`local.properties` 已恢复。

- 2026-10-03：统计页改为 ViewPager2 支出/收入双页面，统计图与排行榜一起跟手移动，保留公共周期及汇总；顶部点击执行平滑翻页，选中横线与文字颜色按 onPageScrolled 连续过渡。两页独立图表和排行适配器，共用期间与模式，空态和排行展开后重新计算页面高度；移除旧 StatisticsSwipeLayout 手势。新增指示线随翻页进度的设备测试源码，设备分组预期 142 项。本轮仅静态复核，未编译、测试或安装。

- 2026-10-03：按用户要求编译并覆盖安装统计左右滑动改动后的 dev；`:app:assembleEverydayDebug` 构建成功（28 秒），ADB 安装返回 `Success`，保留 dev 数据；未操作 release，未运行测试或启动应用做页面验证，`local.properties` 已恢复。

- 2026-10-03：统计页新增左滑收入、右滑支出，与顶部点击共用类型切换入口，保留时间范围、图表和排行模式。使用共享统计布局的方向锁定与距离/速度判定，上下滚动、短滑、多指及系统边缘不触发切换；不循环。该页不是 ViewPager2，不提供跟手翻页动画。本轮仅静态复核，未编译、测试或安装。

- 2026-10-03：按用户要求构建并覆盖安装最新 dev，包含 ViewPager2 月份翻页、年份连续不循环和剩余银行夜间资源。`:app:assembleEverydayDebug` 构建成功（1 分 2 秒），APK 安装返回 `Success`，保留 dev 数据；未操作 release，未运行测试或启动应用做页面验证，`local.properties` 已恢复。

- 2026-10-03：账单月份选择器的年份改为 1–9999 连续范围，关闭年份循环，支持持续上下滑动；月份仍为原有 1–12 选择。本轮仅静态复核，未编译、测试或安装。

- 2026-10-03：账单页采用 ViewPager2 1.1.0 原生月份翻页，右滑上月、左滑下月；账本标题/搜索/日历及浮动按钮固定，统计和账单列表一起移动。月份页独立维护汇总、分页游标与滚动位置，仅保留邻近月份数据，返回刷新及重建恢复当前月份，选择器跳转不经过中间页。新增月份索引单测和翻页设备测试源码，设备分组预期更新为 141 项；本轮仅静态复核，未构建、运行测试或安装，手势与视觉验收待真机验证。

- 2026-10-03：修复银行夜间资源遗漏：补齐另外 25 个不同路径格式的白底银行，包括齐商、青岛、青海、上海农商、上饶和深圳农商；天府黑色标识使用圆形浅色衬底，保留品牌路径。已逐资源静态复核，所有带白色画布的银行矢量均有夜间对应资源；本轮未编译、测试或安装。

- 2026-10-03：按用户要求编译并覆盖安装最新 dev，包含账单条目背景统一与资产品牌图标深色适配。`:app:assembleEverydayDebug` 构建成功（23 秒），`app/build/outputs/apk/debug/app-debug.apk` 安装返回 `Success`，保留 dev 数据；未操作 release，未运行测试或真机页面检查，`local.properties` 已恢复。

- 2026-10-03：补齐资产品牌图标深色适配：32 个银行矢量及花呗增加透明底夜间资源，保留原色与矢量比例；PNG 银行图标仅在深色去除与边缘相连的白色留边并按资源缓存，内部白色细节保留。共用绑定用于资产、归档、银行选择和表单，浅色原始资源不变。本轮仅静态复核，未编译、测试或安装。

- 2026-10-03：账单普通条目及多选未选中条目的背景改用 `surface_light`，与上方统计卡片一致，浅色与深色共用；保留多选选中状态的语义底色。本轮仅源码静态复核，未编译、测试或安装。

- 2026-10-03：按用户要求编译并安装深色模式改动后的 dev。`:app:assembleEverydayDebug` 构建成功（46 秒），产物 `app/build/outputs/apk/debug/app-debug.apk`；ADB 覆盖安装返回 `Success`，保留 dev 数据，未操作 release。本轮未运行单元或设备测试、未启动应用做页面验证；`local.properties` 已恢复。

- 2026-10-03：新增「我的 → 外观」浅色 / 深色 / 跟随系统，默认浅色，使用现有主题偏好与 Material DayNight；`values-night` 覆盖共享颜色，普通卡片、图标、账本管理与分类背景移除固定浅色。切换时保留恢复后的主导航页，品牌图标保持原色。决策见 `2026-10-03-dark-appearance.md`，替代旧仅浅色限制；主题相关测试源码已同步，本轮仅静态复核，未构建、运行测试或安装。

- 2026-10-03：按确认方案统一银行图标的可见尺寸。共用绑定入口为银行图标包裹独立 Drawable，按标识非白／非透明边界居中、等比填满现有容器；边界按资源缓存，采样位图即时回收，原始矢量／PNG 不改写。资产、归档、银行选择、资产表单共用该逻辑，其他品牌图标、数据及数据库版本不变；列表复用继续恢复普通图标尺寸和染色。本次仅静态复核，未编译、测试或安装，尚无运行视觉验收结论。

- 2026-10-03：按用户要求，“再记”创建新录入页时同时携带当前叶子分类 ID，新增与编辑后的入口共用此逻辑；标准模式恢复已有选择时展开所属一级分类。日期和资产继续保留，转账仍无分类；恢复沿用现有叶子分类校验。本次未构建、测试或安装。

- 2026-10-03：按用户要求编译、安装银行选择页改动后的 release。首次构建发现本机签名相对路径仍按项目根而非 app 模块解析，已将被忽略的 `keystore.properties` 更新为 `storeFile=../cardtally-release.jks`，密钥仍在项目根目录且未提交或上传。随后 `:app:assembleEverydayRelease` 构建成功，发布 Lint 通过，APK 签名与保存的密钥一致，包名为 `com.example.cardtally.release` 且不可调试。ADB `install -r` 返回 `Success`，覆盖安装保留 release 数据，dev 未操作；本次未运行额外测试或启动应用。产物为 `app/build/outputs/apk/release/app-release.apk`，两次构建日志存于本机工具链目录 `release-bank-build-2026-10-03*.log`；`local.properties` 已恢复。

- 2026-10-03：按用户要求编译、安装银行选择页改动后的 dev Debug。`:app:assembleEverydayDebug` 构建成功（44 秒），ADB `install -r` 返回 `Success`，保留 dev 数据；release 未操作。产物为 `app/build/outputs/apk/debug/app-debug.apk`，日志位于本机工具链目录 `dev-bank-build-2026-10-03.log`。本次未运行测试或启动应用，v41 迁移将在应用下次打开数据库时执行；`local.properties` 已恢复。

- 2026-10-03：储蓄卡、信用卡入口增加本地银行选择页，共 63 家银行及“其他银行”，按常用与字母分组；银行图标使用打包资源并保留原色，新建和编辑资产及普通／归档资产列表同步展示。银行标识沿用 `category_icon_name`，卡片分类保持原值；数据库 v41 一次性将已有两类卡片（含所有账本与归档资产、旧版无标签 type=1）设为其他银行，仅更新图标字段。旧备份的未识别银行展示时回退其他银行。新增业务决策与图标来源／许可记录。本次未构建、测试或安装，升级迁移尚未在设备执行。

- 2026-10-03：按用户要求编译并安装包含七类品牌资产图标的 dev Debug 版本。`:app:assembleEverydayDebug` 构建成功，产物为 `app/build/outputs/apk/debug/app-debug.apk`；使用 ADB `install -r` 覆盖安装返回 `Success`，保留 dev 数据，release 包未操作。本次未执行测试或启动应用；构建日志保存在本机工具链目录，`local.properties` 已由构建入口恢复。

- 2026-10-03：继续按用户截图为花呗、白条、借呗新增独立品牌矢量图标，替换此前借用的支付宝、京东、微信图标；复用统一目录与保留品牌颜色的绑定逻辑，类型选择、新建资产及已有资产列表同步生效。本次未构建、测试或安装。

- 2026-10-03：按用户截图将支付宝、微信钱包、QQ 钱包、京东资产改为彩色圆形品牌图标，共用图标目录供类型选择、新建资产和资产列表使用；绑定时清除统一染色并填满原图标圆形容器，列表复用时恢复普通图标尺寸与染色。已有分类标签匹配的资产直接显示新图标，不修改数据库；旧支付宝/微信类型无标签时也使用品牌图标。本次未构建、测试或安装。

- 2026-10-02：用户确认已导出备份并要求编译、安装 release。因原发布密钥遗失，已生成新的发布密钥及签名配置；按用户随后要求，将同一密钥保存到项目根目录 `cardtally-release.jks`，本机 `keystore.properties` 改为引用该相对路径，两者均由 Git 忽略，未提交或上传。仓库外保留新密钥备份及旧 Windows 配置。`:app:assembleEverydayRelease` 构建成功，发布构建 Lint 通过，APK 签名已核对为新密钥，包名为 `com.example.cardtally.release` 且不可调试。覆盖安装被 Android 以签名不匹配拒绝后，按用户已完成导出的上下文卸载旧 release 并安装新 APK，两步均返回 `Success`；旧 release 本地数据随卸载清除，备份由用户在新版本导入。日常 dev 包未操作；本次未运行额外测试或启动应用。产物为 `app/build/outputs/apk/release/app-release.apk`，日志为 `app/build/reports/verification/release-2026-10-02/`；`local.properties` 已恢复，工具链移至用户目录持久保存。

- 2026-10-01：账单详情相关 Debug 构建成功；相关 JVM 单测 16/16 通过。隔离设备 UI 用例首次 8/9 通过，发现并修复编辑后“再记”读取新 Fragment 未初始化数据库的问题，重新构建后该失败用例复测通过；删除/手续费数据库用例 11/11 通过，共 20 个相关设备用例均已有通过结果（未运行全套）。Gradle 设备入口首次在 60 秒内未启动用例，改用已编译 verification APK 直接 instrumentation；一次无线离线后由用户恢复连接。最新日常 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。用户确认原调试签名遗失并允许生成新签名，新的 Debug 签名已生成并在仓库外备份；用户明确表示 dev 数据不重要并授权卸载后安装，已卸载旧 `com.example.cardtally` 日常包并安装新签名 Debug APK，两步 ADB 均返回 `Success`；旧 dev 本地数据随卸载清除，release 包未被操作，安装后未启动日常包。`local.properties` 已恢复；日志位于 `app/build/reports/verification/record-details-2026-10-01/`。现有 RecordPresentationTest 新增 4 项回归用例，分组总数同步为 140 项。

- 2026-10-01：当前工作树新增账单详情页：账单、日历、搜索、统计明细、资产流水点击记录统一进入详情，账单条目不再绑定左划操作；详情展示单张信息卡片、附件三列缩略图与全屏预览，底部固定编辑/删除（删除需确认）。数据库门面新增实例级账本作用域，详情及编辑按记录实际所属账本处理，不修改全局当前账本；编辑“再记”继续保留日期、类型、账户及页面所属账本。本次未执行构建、单测、设备测试或安装，尚无运行验证结论。

- 2026-10-01：按用户要求执行 `:app:assembleEverydayRelease`，构建成功并通过发布构建的 Lint 检查；随后使用 `adb install -r` 安装 `app/build/outputs/apk/release/app-release.apk`，返回 `Success`。Release 包名为 `com.example.cardtally.release`，包含固定竖屏约束，与日常 dev 数据隔离。本次未启动应用或执行测试。

- 2026-10-01：按用户要求通过 `adb install -r` 覆盖安装 2026-09-30 构建的日常 dev Debug APK，ADB 返回 `Success`，保留现有应用数据；该 APK 包含竖屏约束。本次未启动应用或执行页面、设备测试。

- 2026-09-30：按用户要求固定竖屏，主 Manifest 的 `MainActivity` 增加 `android:screenOrientation="portrait"`；应用内页面共用该 Activity，源码未设置其他方向覆盖。随后按用户要求执行 `:app:assembleEverydayDebug`，构建成功，产物为 `app/build/outputs/apk/debug/app-debug.apk`，合并 Manifest 已包含竖屏约束。本次未安装或运行设备验证。

- 2026-09-27：用户确认完整备份覆盖设置项、账本账单、重复记账、账单照片与 AI 聊天；恢复采用合并。本地工作树新增备份与合并入口、按来源及原始 ID 的导入映射表（数据库 v38）、设置值类型保存和照片文件恢复，旧 JSON 导入路径保留。后续加入密码保护导出、回滚式导入预检、余额导入快照与显式冲突选择（数据库 v39）、仅空白初始种子清理、已有条目差异报告及已有设备同名设置保留，并关闭 Android 系统自动备份。隔离变体增加备份往返与错误密码测试源码。决策见 `docs/requirements/decisions/2026-09-27-complete-backup-boundary.md`。
- 2026-09-27：静态复核修正缺失父分类引用应回滚导入、来源别名随再次导出传播以避免跨设备往返重复、旧 JSON 导入成功后明确提示无法恢复照片，并避免离开设置页时中断进行中的备份或让已销毁页面崩溃。数据库版本升至 v40，正式合并在 SQLite 事务中记录待应用设置及 ID 映射；若事务后设置提交失败，下次正式导入先幂等重放，预检仍保持只读。已恢复月账单与日历同日排序旧行为（sort_order 升序）。本次未执行构建、单测、设备测试或安装，当前改动尚无运行验证结论。

- 2026-09-26：按用户确认的分类统计与记录加载规则，当前工作树将统计分类改为按叶子分类 ID 汇总，同名分类不再合并；搜索默认全历史，SQL 计算完整匹配总额，结果用日期/排序值/记录 ID 游标分页；月账单、统计明细、日历日明细和资产流水逐页载入，总额、趋势和日历每日汇总独立完整计算。补充了同名分类与跨页检索测试源码。本次未运行构建、单测、设备测试或安装，当前改动尚未经过运行验证。

- 2026-09-26：OpenSpec `ux-consistency-handoff` 的实现项均已勾选，但最终视觉复审仍由用户安排；`visual-review-checklist.md` 整理了复审范围，报告所引用的 UX 截图当前不在工作区。产品所有者已在 `2026-09-26-ai-financial-tools.md` 确认未来账本/资产工具的全 CRUD、安全确认、逐请求外发授权及本地可清除审计；当前 AI 文本聊天实现尚未变化。案头验证和源码差异见 `openspec/changes/ai-ledger-asset-tools/opportunity-validation.md`。

- 2026-09-26：设备验证入口改为 13 个串行组（清单在 `scripts/verification-device-groups.ps1`），独立预编译 verification 测试 APK，每组包括 Gradle 启动/安装/执行最多 60 秒、总设备预算 15 分钟；逐组保存日志并校验全体 34 个测试类、130 项、0 failures/errors/skipped。支持 `-DeviceGroups` 仅运行指定组，`-SkipDebugBuild` / `-SkipUnitTests` 可跳过非目标阶段；未选择设备测试时不触碰设备。超时输出最后完成的用例和有限时设备诊断，0 项启动的设备连接或 instrumentation 启动异常只重试一次。此前连接真机两轮分组完整验证均 **130/130 PASS**，各成功组约 18–42 秒；无线 ADB/UTP 偶发 0 项启动崩溃仍可能发生，日志保留初次失败，重试通过不等于该设备问题已根治。1 秒强制超时演练正确返回 TIMEOUT，写入诊断并恢复设备原熄屏设置。协作规则现明确：Debug 构建、单测、设备测试、安装和真机验证只在用户明确要求时执行。本次收拢已分别提交数据层拆分和验证脚本，本次未运行构建或测试；此前通过记录不等于对当前提交组合重新验证。

- 2026-09-23：录入与重复记账的共享资产选择器改为 `FragmentResult` 回传资产 ID 和转入选择标志，普通录入及重复记账页分别用 view 生命周期订阅；弹层显示与关闭时普通录入页仍恢复键盘状态。重复任务页已去掉按子视图索引修改分隔线的运行时代码，并改为滚动区域与固定金额键盘在垂直方向各自占位，防止状态行被键盘覆盖。设备全套回归曾因 10 分钟熄屏后 Activity 进入 saved state 而产生 `Can not perform this action after onSaveInstanceState`；验证脚本现临时延长到 30 分钟、唤醒设备并在完成后恢复原设置，还会检查 Gradle 成功/失败标记。最终完整验证 **130/130，0 failures / 0 skipped，报告用例耗时 21.795 秒**。日常 APK 已覆盖安装，真机核对重复任务状态行滚到键盘上方、普通录入转账双资产和重复任务资产选择结果。`fragment_add_record.xml` 当前不用于生产录入页，但仍由部分设备布局测试引用，不应直接删除。

- 2026-09-23：继续提取录入、统计和数据库边界：新增纯 Kotlin `RecordEntryValidator` 统一金额、手续费、叶子分类及双资产转账校验；新增 `RecurringScheduleCalculator` 集中初次到期日、缺失日跳过、间隔和后续日期计算，`DatabaseHelper` 与重复任务编辑页均调用该计算器；统计分类父子聚合及排名迁至 `StatisticsRankingBuilder`；记录 SQLite `ContentValues` 与 Cursor 映射移至 `RecordSqlMapper`，分类树排序移至 `CategoryTreeOrdering`；重复任务读写、校验、Cursor/ContentValues 映射迁至 `RecurringRecordRepository`，`DatabaseHelper` 保留原兼容 API 和跨账本记录生成编排。单元测试覆盖调度、录入校验、统计聚合和分类树。分类一级卡片描边按 `DESIGN.md` 归零；`verify-ux-resources.ps1` 检查 84 个布局及 60 个引用布局通过。日常 Debug APK 已覆盖安装并确认 `MainActivity` 启动。

- 2026-09-23：数据职责继续拆分：记录存储、查询、写事务、写校验与资产余额效果分别由 `RecordSqlMapper`、`RecordReadRepository`、`RecordWriteRepository`、`RecordWriteValidator`、`RecordAssetBalanceRepository` 管理；重复记账由 `RecurringRecordRepository` / `RecurringScheduleCalculator` 管理；分类读写/校验/排序/default seeding 分别由 `CategoryReadRepository`、`CategoryWriteRepository`、`CategoryHierarchyValidator`、`CategoryTreeOrdering`、`CategoryDefaultsSeeder` 管理；资产与账本/资产池读写分别由 `AssetReadRepository`、`AssetWriteRepository`、`LedgerReadRepository`、`LedgerWriteRepository` 管理；统计和 AI 持久化分别由 `RecordStatisticsRepository`、`AiChatRepository` 管理。`DatabaseSchemaCreator`、`DatabaseSchemaUpgradeManager` 负责建表/升级分发，已删除 return 后不可达的旧迁移代码。`DatabaseHelper` 留作兼容门面、表与索引常量、版本 migration hooks 及少量跨协作者协调。验证：最新完整验证脚本 130/130 通过，JVM 单测、Debug 构建通过，日常 Debug APK 已安装并启动。后续只剩把版本 hook/表常量进一步移出门面等可选收口。

- 2026-09-20：重复记账功能已落地：支持每日/每周/每月/每年/间隔周期、结束日期、启停、跨账本展示，以及支出/收入/转账任务；转账任务分别保存转出与转入资产 ID，资产选择范围按任务账本过滤，选择任务账本不会切换应用当前账本。每月 31 日和每年 2 月 29 日在目标日期不存在时跳过执行。相关实现位于 `RecurringRecordEditFragment`、`RecurringRecordsFragment`、`RecurringRecordScheduler`、`RecurringRecordWorker` 与 `DatabaseHelper`。

- 2026-09-20：曾修复普通「记一笔」转账资产点击无效的回归：当时共享选择器改用宿主接口后，普通录入页未收到选中回调；弹层关闭还需恢复金额键盘。后续回调契约已由 2026-09-23 项改为 `FragmentResult`，不再按宿主类型分流选择事件。

- 2026-09-20：分类面板一级分类卡片保持白色：`item_record_category_group.xml` 显式设置卡片、标题区域和子分类区域为白色，并在 `RecordCategoryGroupAdapter` 绑定时清除 MaterialCardView 前景层与运行时背景覆盖。该视觉修复已完成 Debug/Release 构建并安装验证。

- 2026-09-13：资产管理页统一使用一个多选入口，顶部独立“合并”入口已移除；普通状态右上角使用 `tabler_list_check` 多选图标，进入选择状态后切换关闭图标，底部保留删除与合并操作。合并选择同资产组内两个账本后再明确选择保留目标；资产组拆分入口和手势不再提供。

- 2026-09-13：资产管理页保留页内“合并账本”入口，但合并改为在本页进入选择模式：先选择同一资产组的两个账本，再明确选择保留目标，主账本参与时固定保留主账本，跨组选择会在选择阶段拦截；确认前展示源/目标和记录数量，成功后才清理选择状态。移除了账本行上的“拆分为独立资产组”入口和手势，不再提供现有资产组拆分功能。

- 2026-09-13：在“我的 → 管理”加入 JSON 导入/导出。`DataTransferManager` 导出账本、资产组关系、分类、资产、记录、AI 会话/消息及现有 SharedPreferences（包括 API Key），金额保留数据库整数分；导入采用合并模式，按实体内容映射 ID、记录和消息去重，未知实体新建，字段异常使用默认值或跳过并显示统计。文件操作使用系统文档选择器，导入导出均在后台线程执行；当前附件保留原有 URI 引用，未复制二进制文件。

- 2026-09-13：新增 `scripts/run-android-verification.ps1` 作为有界验证入口。它串行运行 `:app:assembleEverydayDebug`、`:app:testEverydayUnitTest`、`:app:connectedVerificationDebugAndroidTest`，默认阶段超时 10/5/8 分钟；每阶段写独立 stdout/stderr 日志，遇到失败或超时立即停止，超时返回 124 并清理 Gradle 子进程及 verification 包，不操作日常/release 包。验证结果：完整入口 **PASS**（编译、JVM 单测、110 项隔离设备测试均通过）；`-SkipDeviceTests` 入口 **PASS**。

- 2026-09-13：金额内部精度优化已落地一部分：项目只保留 `dev`、`verification` 两个 flavor，release 使用 `.release` applicationId；beta flavor 和 beta 首启清理逻辑已移除。数据库版本升至 v32：记录/资产/撤销余额金额列使用 SQLite `INTEGER` 分，应用模型与 UI 仍使用元单位 `Double`，边界通过 `Money` 转换（如 UI `1.22` ↔ DB `122`），键盘表达式改为整数分计算；记录写入/更新与资产余额效果纳入事务并加数据层校验；当前核心查询索引已加入，`getTodayRecordsPage()` 已补当前账本条件。注意：当前仍保留旧共享资产关系表和旧迁移代码作为兼容源码，尚未完成 asset pool / attachment 表级范式删除；日常旧库迁移仍是后续独立范围。

- 2026-09-13：按用户要求移除 beta 应用后，`assembleEverydayRelease` 成功并安装到 PNM-AN10，包名为 `com.example.cardtally.release`；dev 编译和 JVM 单测通过。移除 beta 后重新执行隔离设备测试时，构建和测试 APK 安装完成并启动 111 项测试，但 8 分钟内没有结束，验证入口按设计返回 `TIMEOUT` 并清理测试进程；未将该轮设备测试记为 PASS。手机上的旧 `com.example.cardtally.beta` 包已卸载；当前设备保留 dev、release 及测试专用 verification 包。

- 2026-09-13：修复 AI 回复出现整片 `null`，并支持展示模型思考过程。根因：`MiniMaxPayloadParser` 用 `optString("content")`，而 `org.json` 在键存在但值为 JSON `null` 时返回字符串 `"null"`；`deepseek-flash` 流式时把思考放在 `delta.reasoning_content` 且 `delta.content` 为 `null`，于是每个思考分片都追加一个 `"null"`，最终随消息落库（历史不清理，按用户选择）。修复：新增 `JSONObject.stringOrNull`（`!has || isNull` 视为无），流式同时解析 `content` 与 `reasoning_content`（兼容 `reasoning`），非流式读 `message.reasoning_content`；`MiniMaxChatResult` 的 `Success/StreamingChunk/StreamingDone` 增加可空 `reasoning`，`MiniMaxClient` 分别累积正文与思考。展示：`AiChatMessage` 增加 `reasoning`，`ai_chat_messages` 增加 `reasoning_content`（`DATABASE_VERSION 30→31`，`onUpgrade` 用 `ensureColumn`），`item_agent_message.xml` 在回答气泡上方加可折叠「思考过程」块（默认收起 2 行预览，流式时自动展开、答案开始后收起，点击标题切换），`AgentChatAdapter`/`AgentFragment` 同步渲染与落库；思考内容不回传给模型。验证：`:app:testEverydayUnitTest` 通过（新增 6 条解析回归）；`:app:assembleEverydayDebug` 成功；`:app:connectedVerificationDebugAndroidTest` **110/110、约 32 秒**（新增 `AgentReasoningMessageTest` 4 项、`DatabaseHelperAgentChatSessionTest` 思考往返 1 项）。PNM-AN10 真机真实请求：`layout_agent_reasoning` 出现、思考正文与回答正文均无 `nullnull` 连续串，回复正常（思考文本里出现的 “null” 是模型自身措辞，非解析结果）。

- 2026-09-13：修复录入金额的 ¥ 间距与长金额自适应，并修掉一个导致整轮设备测试卡死的布局死循环。新增 `util/EntryAmountLayoutController`：去掉快速布局 `edit_amount` 的 `minEms`、把 ¥ 的 `marginStart` 收到 6dp，短金额时字段保持 `wrap_content` 让 ¥ 紧贴数字；文本超出备注列剩余宽度时把字段钳到可用宽度并按宽度比例缩小字号（下限：快速 14sp、标准 12sp，`TextPaint` 推算、不依赖框架 autosize）。**根因修复**：控制器最初在 `OnGlobalLayoutListener` 里无条件 `row.requestLayout()`，形成“全局布局→applyForWidth→requestLayout→全局布局”的死循环，使 `AmountKeypadRenderTest.keypadOpensInARealActivity_andKeepsItsLabels` 的 `waitForIdleSync()` 卡到 **337 秒**，整轮 6 分 13 秒并因设备 5 分钟熄屏触发 12 个 `IllegalStateException: Can not perform this action after onSaveInstanceState` 假失败。现改为仅当字段宽度或字号实际变化时才 `requestLayout()`，并加重入保护。验证：`:app:testEverydayUnitTest` 通过；`:app:assembleEverydayDebug` / `:app:assembleEverydayRelease` 成功；`:app:connectedVerificationDebugAndroidTest` **105/105、约 30 秒**（`AmountKeypadRenderTest` 由 337s 回到秒级，新增 `EntryAmountLayoutTest` 4 项含真机布局死循环回归）。Release 已重装（`com.example.cardtally.release`）；PNM-AN10 真机复核：短金额 `¥ [402,1298][439,1379]` 与金额左缘间距 6px（约 2dp）；输入 19 位 `1000000000000000000` 时金额字段仍被钳在 `[445,1324][984,1385]`（高度由 121px 收到 63px，即字号已缩小）且文本完整、`¥` 仍紧贴。

- 2026-09-12：新增转账手续费与转账账户大卡。业务规则见 `docs/requirements/decisions/business_rules.md` 第 9 节：手续费仅转账；转出资产扣「金额+手续费」、转入资产加「金额」；删除对称回滚；手续费计入支出总额与支出趋势、不计入分类；列表显示「含手续费」。实现：`Record.fee`；`DATABASE_VERSION=30`，`records` 与 `record_deletion_undo` 各加 `fee REAL NOT NULL DEFAULT 0`（`onUpgrade(oldVersion<30)` 用 `ensureColumn`）；`createRecordValues`（仅 `type==2` 写入）、`createRecordFromCursor`、`createRecordDeletionUndoValues`、`applyRecordAssetEffect`、`getTotalByType`/`getTotalByTypeAndDateRange`/`getMonthlyStatistics` 全部按规则处理；`RecordFormState.feeBuffer` 支持草稿恢复。`AmountKeypadController` 新增 `bindTarget`/`selectTarget`/`resetTarget`，金额与手续费共用一个键盘并按当前目标输入。快速与标准布局都把转出/转入改为独立 `transfer_accounts_block`（`row_asset`/`row_destination_asset` 整行大卡 + 交换），支出/收入改用 `row_asset_single`，转账出现 `row_fee`/`edit_fee`；标准模式移除旧的 `removeView/addView` 行重排。`item_record.xml` 新增 `text_fee`，`DateGroupAdapter`/`RecordAdapter` 在转账 `fee>0` 时显示「含手续费」。验证：`:app:testEverydayUnitTest` 通过；`:app:assembleEverydayDebug` 成功；`:app:connectedVerificationDebugAndroidTest` **101/101**（新增 `DatabaseHelperTransferFeeTest` 4 项、`QuickRecordLayoutTest` 键盘目标切换与双布局转账卡用例）。真机（PNM-AN10）复核：快速转账 `transfer_accounts_block [48,437][1032,1201]`、转出/转入卡显示「请选择转出/转入资产」、`row_fee`+`edit_fee` 存在、键盘贴底 `[0,1622][1080,2354]`；标准转账同样显示两张整行大卡与手续费行。验证后偏好保持「快速模式」。


- 2026-09-12：按用户参考图把快速模式改为「顶部类型行 + 分类白卡 + 固定组合面板 + 常驻键盘」的结构，并修复转账模式下键盘悬空。`fragment_add_record_quick.xml` 根节点改为 `ConstraintLayout`：键盘 `bottom→parent.bottom`、面板 `bottom→键盘.top`（间距 12dp）、分类白卡 `top→类型行.bottom` 且 `bottom→面板.top`、高度 `0dp`，因此分类卡在转账时 `GONE` 也不会把键盘推离底部（旧 `LinearLayout` + `weight=1` 占位在 `GONE` 时失效，导致键盘下方出现空白）。唯一组合白卡 `quick_record_panel` 紧贴键盘上方，包含备注(`edit_description`)+`¥`前缀(`text_amount_prefix`)+金额(`edit_amount`，hint `0.00`)、紧凑缩略图条 `card_photo_preview`、以及时间(`row_date`/`text_date`，今天显示「今天」)、资产(`row_asset`/`text_asset_value`，快速模式显示「无账户」)、附件(`btn_take_photo` 整块可点 + `text_photo_count` 显示「附件(n/max)」)；转账时 `row_destination_asset` 与 `btn_swap_transfer_assets` 在第二行可切换。`layout_amount_keypad_quick.xml` 按参考图重排：数字区 `123/456/789/.0再记`，右栏 `⌫/−/+/完成`。`AddRecordFragment` 删除 `quick_record_scroll` 避让逻辑，新增 `rootView` 引用修正 `onCreateView` 阶段 `getView()` 为 null 导致附件计数/分类空态未绑定的问题；缩略图在快速模式收紧到 64dp。`item_category_selector.xml` 名称 14sp、图标 40dp。验证：`:app:testEverydayUnitTest`、`:app:assembleEverydayDebug` 成功；`:app:connectedVerificationDebugAndroidTest` **95/95**（新增键盘贴底回归用例 `quickLayout_keepsKeypadPinnedToBottomWhenCategoryCardIsHidden`）；PNM-AN10 真机层级确认支出模式 `quick_record_panel [48,1237][1032,1586]`、键盘 `[0,1622][1080,2354]`，转账模式分类卡 `GONE` 后 `quick_record_panel [48,1093][1032,1586]`、键盘仍为 `[0,1622][1080,2354]`（底边贴内容区底），`text_date=今天`、`text_asset_value=无账户`、`text_photo_count=附件(0/3)`、`btn_save_and_add` 位于数字区底行、`btn_save` 位于右栏底部。
- 2026-09-12：记一笔/编辑记录新增可切换布局模式。`RecordEntryModePreferences`（`record_entry_mode_prefs` / `record_entry_mode`，默认 `standard`，非法值修复为 `STANDARD`）持久化 `STANDARD` / `QUICK`。「我的」一级页新增「记一笔模式」行（`card_record_entry_mode` / `text_record_entry_mode`），点击进入二级页 `RecordEntryModeSettingsFragment` + `fragment_record_entry_mode_settings`（沿用语言设置的单选交互，返回时 `SettingsFragment.onResume()` 刷新当前值）。`AddRecordFragment` 按偏好 inflate `fragment_add_record` 或 `fragment_add_record_quick`；`EditRecordFragment` 继续继承，因此新增与编辑都跟随模式。
- 快速模式：页内 `recycler_quick_categories`（`GridLayoutManager` 3–5 列）只平铺叶子分类，`CategorySelectorAdapter` 改为稳定 ID + 勾选标记 + 完整路径 contentDescription；金额键盘常驻（`layout_amount_keypad_quick`），数字区 `123/456/789/.0再记`、右栏 `⌫/−/+/完成`。`AmountKeypadController` 新增 `alwaysVisible`、`hideForModal`/`restoreAfterModal`、`hideForSoftKeyboard`/`restoreAfterSoftKeyboard`，键位查找改为 null-safe 以兼容无 `keypad_confirm`/`keypad_hide` 的快速键盘，并保持 `AddAssetFragment` 默认行为不变。备注获焦时临时隐藏金额键盘，日期/资产弹层关闭后恢复；快速模式转账行只切可见性，不复用标准模式的 `removeView/addView` 重排。
- 快速模式不改变业务语义：仍只选叶子分类并保存 `category_id` 与快照；转账仍需转出/转入且不能相同（`saveRecord` 新增统一校验，并校验分类仍为叶子）；不改数据库结构与 `Record` 字段。
- 验证：`:app:testEverydayUnitTest` 通过；`:app:assembleEverydayDebug` 成功；`:app:connectedVerificationDebugAndroidTest` **94/94**（新增 `RecordEntryModePreferencesTest` 4 项、`QuickRecordLayoutTest` 3 项）。真机（PNM-AN10）`uiautomator dump` 复核：设置行默认「标准模式」→ 二级页选中并持久化 → 返回刷新为「快速模式」；快速布局实测 `recycler_quick_categories [72,461][1008,989]`、键盘 `[0,1622][1080,2354]` 常驻、`完成 [804,2156][1050,2312]`、`再记 [804,1988][1050,2144]`（各 82×52dp），`layout_buttons` 与 `keypad_confirm` 按设计不存在。验证后已把偏好切回标准模式。
- 该功能的未覆盖项（不得当 PASS）：TalkBack、字体 2 倍下快速布局排布、深色主题（仓库 `values-night` 为空）。
- 2026-09-12：分类图标浏览改为共享的“左分组 + 右图标网格”组件（`IconBrowserBinder` + `CategoryIconGridAdapter`），图标只显示图形、仍带可访问名称（`icon_featured_labels` 优先，否则英文名）。每组精选约 60–100 个（`IconCategoryCatalog.groups`，共 915），新增/编辑分类、记一笔子分类、账本图标四个入口统一使用 `IconPickerDialog` 的分组浏览；按字母序的全量弹窗（`IconPickerAdapter`/`IconPickerSelectionState`/搜索）已删除。旧图标若不在精选集，选择器顶部显示“当前图标”并可重选；保存键仍是 `tabler_xxx`。补齐 `app/src/main/assets/third_party/tabler_icons/LICENSE`（MIT）。验证：`:app:testEverydayUnitTest` 73 项 0 失败（新增 `IconCategoryCatalogTest`），`:app:assembleEverydayDebug` 成功。
- 2026-09-12：Gradle 变体拆分为 `dev`（日常，applicationId `com.example.cardtally`）与 `verification`（重置数据库的设备测试，applicationIdSuffix `.verification`）；release 使用仓库外 keystore 并加 `.release` 后缀，与 debug 数据隔离。日常命令 `:app:assembleEverydayDebug` / `:app:assembleEverydayRelease` / `:app:testEverydayUnitTest`，隔离设备测试 `:app:connectedVerificationDebugAndroidTest`。签名细节见 `AGENTS.md` 第 6 节。
- 2026-09-11（第七轮）已按第六轮视觉复核修复 UX15（新建账本现有资产组选择区）与 UX16（共用金额键盘浅色主题下字符不可见，P0）。证据见 openspec ux-consistency-handoff 的 implementation-report.md「第七轮实施」；**仍待用户视觉复审，变更未归档**。
- UX16 根因：主题把 framework `Button` 换成 Material3 `MaterialButton`，父样式 `android:background=@empty`，而 `android:background` 一旦设置会让 MaterialButton 跳过 `backgroundTint`，按键最终无背景。已把键盘按键改成 `<TextView>` 并显式声明 `bg_keypad_key` / `bg_keypad_key_primary`（普通键浅底深字、确定键黑底白字，48dp、12dp 圆角）。XML 文本属性不再是判据：`AmountKeypadRenderTest` 用 inflate→measure→`draw(Canvas)` 逐键断言显式不透明表面、对比度 ≥4.5:1、≥48dp、键心出现 ≥2 种像素（真实字形已绘制），并在真实 `MainActivity` + `AddRecordFragment` 的生产 `bind()` 路径上复核。
- UX15：资产关系卡内新增全宽 `ledger_setup_group_row`（14sp「选择资产组」标签 + 16sp 组名 + 12sp「成员 + 资产数」摘要 + 20dp 矢量 chevron，minHeight 64dp，整行可点击可聚焦，带整行 contentDescription），与模式行分离；模式行只保留通用说明，不再重复组摘要；模式行只切模式，只有该行打开 BottomSheet；独立模式整段（含分隔线）隐藏。
- 第七轮验证：静态脚本 73/51 PASS；JVM 78 项 0 失败；`assembleDebug` 成功；隔离设备全套 **87/87**（新增 `AmountKeypadRenderTest` 4 项、`LedgerSetupFormTest` 增至 8 项）；APK 已覆盖安装，`CardTally.db` 仍在。
- 第七轮真机复核（原 BLOCKED 已解除）：用 `uiautomator dump` 取精确 bounds 后实测——点击 `edit_amount [318,545][984,665]` 弹出键盘 `[0,1622][1080,2354]`，15 个按键各 246×156px（82×52dp），`⌫`/`−`/`+`/`确定` 文本均在下发可见，`确定` 为黑底白字；点 `1` `+` `2` → 输入框 `1+2`、按钮变 `=`，点 `=` → `3.00`、按钮回 `确定`。截图 `screenshot/ux16_keypad_light.png`、`ux16_keypad_equals.png`、`ux15_ledger_form.png`。注意：本机第一屏截图是 1080×2420，按 dp 估算坐标会错位（曾被误判为「adb 点击不可靠」），真机操作前先用 `uiautomator dump` 取 bounds。
- 第七轮未覆盖（不得当 PASS）：深色/跟随系统主题（仓库 `values-night` 为空、`ThemeHelper` 恒返回 light，无法给出真实证据，已按主题 token 编写）；字体 2 倍下键盘/表单排布截图；TalkBack；UX15 非主/空组真机截图（由隔离测试覆盖）。

- 2026-09-11（第四轮）已按 OpenSpec ux-consistency-handoff 第6/7/8节实施：第三轮遗留 F1—F6、UX13 账本页统一、UX14 资产组/同组合并/跨账本流水。逐项证据见该目录 `implementation-report.md` 与 `tasks.md`；**最终视觉复审仍待用户安排，变更未归档**。
- 设备测试安全改造：`app/build.gradle` 新增 `verification` flavor（`applicationIdSuffix ".verification"`）；会 `deleteDatabase("CardTally.db")` 的设备测试通过 `testing/IsolatedTestGuard.kt` 只在隔离变体运行。日常命令仍为 `:app:assembleDebug` / `:app:testDebugUnitTest`，`devDebug` 产物镜像回 `app/build/outputs/apk/debug/app-debug.apk`；设备测试用 `:app:connectedVerificationDebugAndroidTest`。若变体名歧义，显式等价任务为 `:app:assembleEverydayDebug` / `:app:testEverydayUnitTest`。
- 已落地数据能力：`getAllRecordsByAssetId`（按 assetId 跨账本、每行一次）、`getAssetGroups`（按稳定池根去重）、`createLedgerInAssetGroup`（单事务）、`validateLedgerMerge` / `mergeLedgerInto(source,target)`（单事务、同组校验、主账本保护、第三方共享引用重定向）；旧的 `mergeLedgerIntoCurrent` 已删除。
- 已落地页面：新建/编辑账本统一白卡并直选独立/现有资产组；账本/资产管理页新增可发现「合并」入口 + 保留目标选择 + 二次确认；资产详情按 assetId 显示跨账本流水，金额下方显示所属账本名（`Record.ledgerId/ledgerName`，仅该页使用）。
- 记录项 `item_record.xml` 改为 `RecordRowLayoutController` 驱动：金额过长或字体放大时移到独立整行，金额用框架 auto-size 且不低于 14sp，名称最多两行；不再省略金额。
- 第五轮闭环验证：静态脚本 73 布局/51 引用 PASS；JVM 78 项 0 失败；`assembleDebug` 成功；隔离设备套件 **80 项全通过**。原 5 个失败均为过期测试契约：资产名称绑定、v9 财务保留和把合法 `transfer` 当非法 token，现已按当前源码/决策修正。
- UX09/UX10 补齐：AI fake 生命周期现含配置缺失且确认 sender 零调用；新增金额键盘→日期/资产/分类真实弹层测试、42 单元日历、640×320dp/2倍字体短视口测量。日期弹层实测底部操作裁切后改为“日历滚动 + 底部操作固定”。
- 未覆盖（不得当 PASS）：最终视觉复审、图标选择后自动关闭的人工真机点验、TalkBack、UX13 全组合人工观感、AI 真实请求链路。该折叠设备的强制横屏坐标跨 display 不一致，不能作为视觉坐标 PASS；自动化改用不旋转设备的横屏布局测量，避免 instrumentation 清理挂起。

- 2026-09-11新增已确认需求：独立/现有资产组选择、同组合并、资产详情跨账本流水及账本名称标签。决策见 `docs/requirements/decisions/2026-09-11-ledger-asset-groups.md`；实施规划见OpenSpec ux-consistency-handoff的UX14与tasks第8节。上述数据层与页面已于第四轮实施，见本文件第一节与实施报告。

### 2026-09-11 第三轮复核与新增账本页规划

- 最新结论见 `openspec/changes/ux-consistency-handoff/recheck-2026-09-11.md`：默认竖屏图标搜索键盘复测通过，选择后不关闭仍复现；第三轮未整体通过。历史测试结果不代表本次重新执行。
- 新建/编辑账本 UX13 已加入该变更的 design、spec 与 tasks 第7节，仍待实施；第6节是第三轮遗留项。本轮仅更新规划，未修改应用代码。
- 用户日常应用不得运行自动卸载目标包的测试流程。测试先核对安装清理行为，优先隔离环境；详细安全说明见最新复核报告。

## 2026-09-09 UX 实施（按 OpenSpec ux-consistency-handoff 执行）

- 实施模型按 `openspec/changes/ux-consistency-handoff/` 的 design.md 与 spec 落地代码，已完成项见同目录 `implementation-report.md`；最终视觉验收仍待用户安排，未自行归档 OpenSpec 变更。
- 已落地：设置行右向 chevron（UX01）；共享二级头 minHeight56/标题22 与 AI 配置页真实相邻布局、资产流水“返回+标题+编辑+更多”及置顶/归档/删除移入菜单（UX02）；UX03 触碰目标加高（记录/资产/分类滑动动作、分类 Tab、日期弹层“选择今天”、记录关闭与拍照、搜索取消/筛选）；信息文本语义色与字号（UX04）；常规主按钮统一黑底 12 圆角并转 MaterialButton（UX06）；图标选择以图标名为稳定选中态 + 勾选标记 + 选中朗读，新增纯 Kotlin 选择模型与单测（UX07）；图标浏览受限高双列滚动 + 全入口搜索 + 分组标题本地化与精选标签（UX08，部分精选标签未覆盖全部组内图标）；记一笔打开弹层前收起系统键盘并做图标选择器可用高约束（UX09，只实现代码侧，组合未全测）。
- 静态脚本 `scripts/verify-ux-resources.ps1` 通过（71 布局 / 49 引用）；`testDebugUnitTest` 55 项 0 失败；`assembleDebug` 成功；最新 `app-debug.apk` 已安装到当前设备。截图证据存于根目录 `screenshot/`（`ux01_settings_after.png`、`ux09_date_sheet.png`）。
- 风险类（UX05 长金额、UX09 多种键盘/横屏/大字体组合、UX11 若干可达页面硬编码文案）只完成代码侧可达部分，未声明全部组合真机通过；具体逐项 PASS/FAIL/BLOCKED 见 `implementation-report.md`。

### 2026-09-09 复审返工（review.md 的 R1—R5）

- 审查给出 `review.md`：暂不通过，列 R1（图标搜索键盘遮住取消）、R2（停止后重发缺少请求身份隔离）、R3（停止回复未同步消息适配器）、R4（精选图标浏览未文字化）、R5（未实施项与测试数量）。
- 返工已落地：图标选择器改为 `BottomSheetDialog` 并监听窗口 insets/IME 重排网格（R1，已在真机验证键盘弹起后关闭按钮/网格位于键盘上方）；`MiniMaxClient` 每请求独立取消句柄 + `AiRequestIdentity` 请求身份过滤停止后的迟到回调（R2，含 `AiChatSender` 接口与 `AgentFragment.senderFactory` 测试注入口）；停止时同步 `AgentChatAdapter.finalizeStreamingMessage` / 空占位 `discardStreamingPlaceholder`（R3）；精选图标只显示有中英标签的项、12sp、选中分组独立底色、按可用高度夹紧、别名搜索（R4）；周期弹层与账本保存按钮统一 12 圆角、长金额布局测量测试、空资产“入口隐藏→指向我的→账户资产”动态指引（R5）。
- 返工后：`testDebugUnitTest` 为 **68 项、0 失败**；`RecordRowLayoutMeasurementTest`（androidTest，仅 inflate+measure，不写用户数据）2 项设备测试通过；`assembleDebug` 成功；静态脚本通过；APK 已重装。图标选择器键盘弹起验证：关闭按钮 y=807—951、网格底 y=1491，均在键盘上方。
- 仍待办：UX09 多键盘/横屏/大字体矩阵、UX11 剩余硬编码与空资产隐藏入口动态指引（已完成该指引）、UX07/UX10 适配器点击+保存链路与 AI fake 生命周期 Fragment 级测试；逐项见实施报告。


## 2026-09-09 UX 一致性检查

- 续检：AI 页改为自适应垂直布局，配置提示卡可滚动。新增 `AgentLayoutIsolationTest` 三项设备布局测试通过，覆盖大字体、多行输入、长消息、流式文本更新和配置卡滚动；不访问数据库/API。完整键盘、聊天生命周期及非空财务页面仍未验证，见检查记录。

- 已将用户最新灰底、纯白圆角、无主体卡片描边/阴影基准补入 `DESIGN.md`，新增共享 `bg_card_surface` 与次要操作背景。
- 本轮统一 API 配置、AI 会话、日期/资产/分类/周期弹窗、资产流水摘要、资产表单、账本/分类面板及录入底栏等残留样式；保留输入边界和语义色。
- 新增 `scripts/verify-ux-resources.ps1`；当前静态检查通过（71 个布局解析，49 个代码/include 引用布局）。
- 本次最终 `assembleDebug` 成功；`testDebugUnitTest` 为 49 项、0 失败、0 错误。最终 APK 已安装，资产空状态说明已在设备层级中确认可见。
- 页面覆盖、已做设备检查与未验证状态详见 `ux-consistency-audit.md`。不应将本轮描述为全部页面所有交互已通过真机回归。

以下内容用于帮助后续 AI 快速识别仓库的最近实现状态，避免把已落地的内容继续误判为"规划中"。

## 2026-04-06 已落地状态

- 旧的 `The Curated Chronicle / 静奢理财日记` 视觉方向已废弃；当前视觉契约为根目录 `DESIGN.md`。
  - `app/src/main/res/values/colors_light.xml`
  - `app/src/main/res/values/styles.xml`
  - `app/src/main/res/drawable/bg_circle_primary_container.xml`
  - `app/src/main/res/drawable/bg_summary_item.xml`
- 底部导航已加入 `AI Agent` 入口，并新增 `AgentFragment.kt` 与 `fragment_agent.xml`
- 以下页面已完成一轮明显的 UI / 信息层重设计：
  - `AddRecordFragment` / `fragment_add_record.xml`
  - `AssetFragment` / `fragment_asset.xml` / `item_asset.xml`
  - `StatisticsFragment` / `fragment_statistics.xml` / `item_statistics.xml`
  - `SettingsFragment` / `fragment_settings.xml`
- 旧版 Stitch 设计导出与“静奢理财日记”视觉指南已移除；当前视觉入口为根目录 `DESIGN.md`。

## 2026-04-06 本地构建修复

- 修正 `app/src/main/res/values/colors_light.xml` 中的非法颜色值 `#Transparent`
- 补齐新布局实际引用到的兼容颜色别名
- 修正 `app/src/main/res/layout/fragment_asset.xml` 中非法的 `android:gravity="baseline"`
- 在以上修复后，`./gradlew assembleDebug` 和 `.\gradlew.bat assembleDebug` 已验证可通过

## 2026-04-07 最新代码现实

- `MainActivity` 继续统一承载浮动底部导航，不在页面内部重复实现导航
- 底部导航文案已调整为中文：`账单 / 统计 / 资产 / AI 助手 / 我的`
- `home / assets / agent / me / records` 的当前实现仍需以源码复核，不再以历史 Stitch 导出作为视觉依据
- `Agent` 页底部输入区已上移，避免与活动级底部导航重叠
- `EditRecordFragment` 已不再维护独立 UX 布局，而是直接复用 `fragment_add_record.xml`
- `fragment_edit_record.xml` 已移除，新增记录与编辑记录现在共享同一套录入 UX 基准
- `EditAssetFragment` 已切换为复用 `fragment_add_asset.xml`
- `fragment_edit_asset.xml` 已移除，新增资产与编辑资产现在共享同一套录入 UX 基准
- 应用已接入应用级中英文国际化，当前支持 `中文 / English`
- 语言切换入口位于"我的"页，并在切换后立即全局生效
- 国际化基础设施集中在 `LanguageHelper.kt`、`app/src/main/res/values/strings.xml`、`app/src/main/res/values-en/strings.xml` 和 `app/src/main/res/xml/locale_config.xml`
- 语言切换当前已做过一轮减闪处理：去掉额外 `recreate()`、补了无动画窗口切换、过渡遮罩，以及避免重复 `setApplicationLocales(...)`
- 但真机从“我的”页切换中英文时仍会轻微闪屏；当前只能算“减轻”，不能算“解决”
- 该问题后续期望方案是更平滑的淡入淡出过渡；如果继续处理，优先沿 `SettingsFragment -> LanguageHelper -> MainActivity/activity_main.xml` 这条链路排查
- "我的"页已新增 `AI 助理` 分组，包含 AI 入口显示开关与 `MiniMax 配置` 二级设置页
- AI 显示开关当前会控制底部 `AI 助手` tab 的可见性，并在关闭时阻止继续停留在 Agent 页面
- `AgentFragment` 已从静态示例页切换为 MiniMax BYOK 聊天页；当前请求默认携带 `stream=true`
- AI 客户端会按实际响应内容识别流式 / 非流式返回：如果收到 SSE / chunk 形态内容，则增量刷新当前 Assistant 气泡；如果返回完整 JSON，则回退为一次性解析完整回复
- `AgentChatAdapter` 已支持对当前流式消息做 payload 级内容刷新，避免每个 chunk 都走整列表重绘
- AI 页面当前支持区分 `TIMEOUT / CANCELLED / INTERRUPTED / NETWORK` 等失败态，不再统一映射为普通网络失败
- 对于取消、超时或中断这类场景，如果 Assistant 内容已经部分到达，当前会优先保留已收到的回复片段，而不是直接丢弃
- AI 设置状态当前使用 `AiAssistantSettingsHelper.kt` 持久化到本地 `SharedPreferences`，并保存 `API Key / 模型 / 完整请求 URL`
- AI 设置中的 URL 语义已改为"完整请求 URL"，客户端不再自动拼接固定 MiniMax endpoint

## 2026-04-09 最新代码现实

- `AgentFragment` 已从"单会话内存态"升级为"SQLite 持久化多会话聊天页"
- AI 助手会话和消息当前由 `DatabaseHelper` 持久化，新增了会话与消息表；切换页面或重启应用后，会恢复上次活动会话与历史消息
- `AiAssistantSettingsHelper.kt` 当前除保存 `API Key / 模型 / 完整请求 URL` 外，也会保存当前活动会话 ID
- `AgentFragment` 左上角菜单已改为本地左滑会话栏入口，可切换历史会话
- `AgentFragment` 右上角头像位已替换为 `+` 号，用于新建会话；默认会话命名格式为"新会话-年月日"
- 会话项当前支持长按重命名，列表渲染由 `AgentSessionAdapter` 驱动
- AI 回复在流式完成后会落库；取消、超时或中断时，如果已有部分回复内容，也会按错误态消息保留下来
- 当前仓库已新增真实测试文件，不再是"只有测试依赖、没有实际测试"状态；现有测试覆盖会话默认命名、AI 会话/消息 SQLite 持久化，以及活动会话 ID 偏好存储

## 2026-04-10 最新代码现实

- 底部导航当前由 `MainActivity` 统一控制一级页 / 二级页显隐；`nav_shell` 会在 `Ledger / Statistics / Asset / Agent / Settings` 等一级页显示，在新增 / 编辑 / 配置等二级页隐藏
- `AgentFragment` 当前在会话抽屉展开时会临时隐藏 `nav_shell`，关闭抽屉后恢复，避免抽屉与底部导航叠层冲突
- Agent 页底部输入区当前已改为与 `nav_shell` 使用同样的左右边距；输入壳静态高度为 `56dp`，发送按钮为 `48dp`，用于保持与浮动底部导航更一致的容器比例
- 底部导航 active indicator 已切换为透明，不再依赖浅白色块高亮当前 tab
- 主题设置当前只保留 `浅色 / 深色 / 跟随系统` 三档；`fragment_custom_theme.xml` 与蓝 / 绿 / 橙彩色主题资源已移除
- `ThemeHelper.kt` 当前会对旧的彩色主题存档值做兜底回退，避免历史 `theme_mode` 越界继续污染运行时
- 当前仓库已新增 `MainActivityThemeApplicationTest` 与 `ThemeHelperTest`，用于验证主题回退与非 AI 页面深色模式应用
- 深色模式修复方向已经从"只在 Agent 页使用主题属性"扩展到更广泛的布局 / Adapter / 资源层：当前已通过主题属性、`values-night/colors_system.xml` 和 `values-night/colors_legacy_light_overrides.xml` 开始收口旧的 `*_light` 直接引用
- "记一笔"金额输入当前默认显示 `0.00`；当该默认值尚未被改动时，点击或聚焦金额框会自动选中默认值，便于直接覆盖输入，同时保存后的金额清空逻辑也会回到 `0.00`

## 2026-04-14 最新代码现实

- 分类系统已升级为**树形层级结构**，支持任意深度（默认最大深度 2，可在设置中调整至 50）
- `categories` 表已新增 `parent_id` 字段，`records` 表已新增 `category_id`、`category_name_snapshot`、`category_path_snapshot` 字段
- 记账记录现在通过 `category_id` 绑定到**叶子分类**（无子分类的分类），并保留快照用于历史追溯
- `CategoryManageFragment` 支持层级缩进展示、父分类选择、删除保护（有子分类或关联记录时禁止删除）
- 新增 `CategoryHierarchySettingsHelper.kt` 用于管理分类层级深度设置（`getMaxCategoryDepth()` / `setMaxCategoryDepth()` / `sanitizeCategoryDepth()`）
- `SettingsFragment` 新增「分类层级上限」设置入口，支持 1-50 的深度配置
- `AddRecordFragment` / `EditRecordFragment` 已改为仅选择叶子分类，并保存 `category_id` 和快照
- 兼容历史数据：唯一命中的分类名称会自动回填 `category_id`；模糊匹配时保留快照，`category_id` 设为 null
- 新增测试覆盖：
  - `DatabaseHelperCategoryTreeTest` - 分类树的 CRUD、层级计算、环检测、删除保护
  - `DatabaseHelperRecursiveCategoryMigrationTest` - 历史数据迁移与回填逻辑
  - `DatabaseHelperRecursiveCategoryQueryTest` - 递归查询方法
  - `CategoryHierarchySettingsHelperTest` - 深度设置的持久化与边界值
- 新增实施计划文档：`docs/requirements/plans/2026-04-13-recursive-category-id-demo-plan.md`
- `activity_main.xml` 中的底部导航壳已调整为更明确的卡片式容器：使用 `MaterialCardView` 承载导航、带 1dp 描边和轻阴影，并将选中项恢复为柔和的胶囊型 active indicator，避免导航看起来像贴底的纯平条带

## 2026-04-16 最新代码现实

- “账本”一级页当前仍使用 `StatisticsFragment`，未拆出独立 `RecordsFragment`
- `StatisticsFragment` 页内已新增 `统计 / 明细` 双视图切换
- 统计视图当前展示分类维度的收入 / 支出聚合结果
- 明细视图当前通过 `DatabaseHelper.getAllRecords()` 读取全部记录，并按日期分组后交给 `DateGroupAdapter` 渲染
- 账本明细视图已复用现有记录编辑与删除交互；删除后会在当前页内刷新列表
- `fragment_statistics.xml` 已从单一统计列表壳更新为带轻量切换控件的账本页壳
- 账本页右上角当前已改为锚点式下拉菜单，用于切换 `统计（支出）/ 统计（收入）/ 明细`，不再使用底部抽屉切换该模式
- 账本折线图当前在 `周 / 月` 周期下，横轴仅显示“日”数字，不再重复显示“月”信息；`年` 周期仍按月份显示
- 当周期为 `ALL / CUSTOM` 时，图表模式会回到饼图，右上图表切换控件会隐藏但保留占位，避免“趋势概览”副标题发生纵向跳动
- 当周期为 `CUSTOM` 时，顶部 `周 / 月 / 年 / 全部` 按钮当前允许无选中态，不再强制高亮某个预设周期
- 从账本明细进入“记一笔”后返回，当前会重新绑定 `recyclerRecords.adapter`，避免因 Fragment View 重建导致列表空白
- 账本明细记录项保留按日期分组与编辑/删除交互，视觉语言、间距和信息排布以当前账本实现为准

## 2026-04-16 录入页最新现实

- `AddRecordFragment` / `EditRecordFragment` 当前继续共享 `fragment_add_record.xml`
- “记一笔 / 编辑记录”主页面当前结构仍以源码为准，后续视觉重做遵循根目录 `DESIGN.md`
- 日期选择已从系统直接弹窗切换为底部抽屉中的 `DatePicker`
- 资产选择已从页内 `Spinner` 切换为底部抽屉列表，当前由 `RecordAssetSheetAdapter` 渲染
- 分类选择已从页内网格切换为树形底部抽屉，当前由 `RecordCategoryTreeAdapter` 渲染，并支持任意深度展开
- 当前录入页仍只允许选择**叶子分类**，并继续保存 `category_id`、`category_name_snapshot`、`category_path_snapshot`
- `AddRecordFragment` / `EditRecordFragment` 当前已统一通过 `nav_shell` 控制二级页进入时隐藏底部导航，而不是单独操作 `bottom_navigation`
- 普通入口进入“记一笔”时，返回会回到发起页面；如果开启“快捷记账”后冷启动直接进入“记一笔”，当前返回会落到账本页
- 当前录入页的下一步精修重点已收敛为：分类抽屉视觉层级、资产抽屉信息呈现、金额区与底部保存区留白

## 2026-04-16 协作技能最新现实

- 根目录已新增 `skills/`，用于存放可直接执行的本地协作 skill，而不是继续把所有 skill 都放在 `docs/collaboration/skills/`
- 当前已提供 3 个根目录 skill：`skills/android-build-debug.md`、`skills/android-install-debug-apk.md`、`skills/adb-current-screen-screenshot.md`
- ADB 截图 skill 当前默认把留档截图保存到根目录 `screenshot/`
- 部分设备存在多 display；如果默认 `screencap` 出现黑图，当前应先执行 `adb shell dumpsys SurfaceFlinger --display-id`，再改用 `screencap -d <display-id>`

## 环境注意事项

- `local.properties` 属于本机环境文件；当前构建依赖其中的 `sdk.dir` 或等效 Android SDK 环境变量，不要提交该文件
- Android Gradle 验证在同一工作区内默认串行执行；不要并行跑任何 `gradlew` / Gradle 任务，尤其不要并行跑 `assembleDebug`、`testDebugUnitTest`、`connectedDebugAndroidTest` 这类共享 `app/build/` 产物的任务，避免因中间产物互踩、命令结果被错误消费、或 `Tool execution aborted` 而误判

## 2026-08-29 交接快照

以下是当前工作区最近一轮 UI、分类图标和录入交互修改的实现事实。后续 agent 仍需回到源码确认细节，不要只依据本节文字。

### 分类图标与列表

- 分类图标系统已迁移到 Tabler Icons：`TablerIconCatalog` 负责资源映射；旧的 `MaterialSymbolCatalog` 及其资源已移除。
- 分类管理、分类选择、账单记录、统计排行、搜索结果和资产选择等涉及分类的列表，当前优先使用分类保存的图标名，并保留名称 / ID 兼容回退。
- 一级分类管理页面已使用实际绑定图标，不再统一显示占位四格图标。
- 搜索记录条目已补齐分类图标解析：优先分类 ID 图标，通用占位图标时按分类名称回退。

### 录入页与编辑页

- `EditRecordFragment` 继续复用 `fragment_add_record.xml`；“记一笔”和“编辑记录”使用同一套录入壳和底部抽屉交互。
- 支出 / 收入 / 转账切换卡片使用独立的 `bg_record_type_tabs.xml`，填充色为不透明 `#FFFFFF`，不再使用 `bg_summary_item.xml` 的半透明填充；选中态仍通过文字加粗和底部指示线表达。
- 录入页主信息卡片使用 `@color/surface_light`（浅色为 `#FFFFFF`），描边宽度为 `0dp`；内部行分隔线仍保留。
- 金额输入当前源码行为：未编辑时默认显示 `0.00`；进入金额输入时清空该默认值；退出输入且仍为空时恢复 `0.00`。如果后续要完全改成“添加备注”式占位提示，需要继续修改 `AmountKeypadController` 与金额字段资源，当前尚未完成该改法。
- 点击日期、资产或分类前，`AddRecordFragment` 会先通过 `AmountKeypadController` 收起金额键盘，避免键盘与 BottomSheet 叠加。
- 编辑账本时已隐藏共用资产、独立资产、资产来源账本及资产来源列表；新建账本仍保留资产关系设置。

### 日期与资产 BottomSheet

- 资产选择 BottomSheet 已移除“无”选项；新建记录首次打开时不默认选中任何资产。
- 资产条目使用白色 `12dp` 圆角卡片、无描边、账单条目风格的图标 / 间距 / 字体；选中状态使用勾选标记而非边框强调。
- 日期选择 BottomSheet 的 compact 日期单元格为 `36dp` 高，日期数字区域为 `32dp × 28dp` 并水平、垂直居中；金额在该日期选择器中不显示。
- 日历页选中日期下方的记录区域使用白色 `12dp` 圆角卡片，空记录时隐藏整张记录卡片而不是留下空白容器。
- 该日历卡片曾发生过 ID 误绑定导致整个月历被隐藏的问题，当前 `card_calendar_records` 已绑定到下方记录卡片，修改时注意不要再次复用错误节点。

### 颜色与卡片约定

- 浅色主题主体卡片前景色统一以 `#FFFFFF` 为基准（`@color/surface_light` / `@color/editorial_surface_lowest`）。页面背景通常为 `#EEEEEE`，不要将页面背景误当成卡片前景色。
- 记账记录、统计、资产、设置、分类管理等主体卡片当前使用白色；收支 / 转账图标底色仍按 `IncomeExpenseColorScheme` 和转账黄色语义显示。
- 涉及视觉调整时继续遵守 `DESIGN.md` 的卡片分组、圆角、无阴影 / 无描边要求；不要把按钮或状态容器的彩色底误改成主体卡片颜色。

### 构建与交接状态

- Debug APK 输出名已从 `CardTally-debug.apk` 改为 `app-debug.apk`。
- 最近一次验证命令：`.\gradlew.bat assembleDebug`，结果为 `BUILD SUCCESSFUL`。
- 最近一次产物路径：`app/build/outputs/apk/debug/app-debug.apk`。
- 当前工作区存在大量既有 UI、Tabler 资源、数据库和文档改动，交接 agent 不应使用 reset / clean / checkout 等破坏性操作清理工作区。
- 本轮主要改动文件包括：`AddRecordFragment.kt`、`CalendarFragment.kt`、`LedgerSetupFragment.kt`、`DateGroupAdapter.kt`、`LedgerDateGroupAdapter.kt`、`LedgerCalendarAdapter.kt`、`RecordAssetSheetAdapter.kt`、`AmountKeypadController.kt`，以及对应的录入、日历和资产 BottomSheet 布局资源。
- 尚未完成自动化真机回归；需要在可用 Android 设备上重点验证：金额键盘切换 BottomSheet、日期单元格布局、资产无默认选择、日历空记录状态、编辑账本隐藏资产关系区域，以及分类图标在搜索 / 账单中的显示。
