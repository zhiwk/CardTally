# CardTally 常驻协作规则

## 会话与阅读

- 一会话一任务；新任务新会话。任务卡用 3–5 行列目标/范围/不做/验收。
- 新会话读本文件、[总索引](docs/index.md)、命中模块/源码入口；决策/视觉/验证只查相关段。先 `rg` / `grep` 定位再分段读；不无定位读超 300 行、不通读 README/DESIGN/归档。未完按需核快照/工作树；截图仅参考/证据。

## OPC 工作方式

- 本地优先的原生 Android 记账/财务陪伴应用；一人公司依目标切换产品/工程/测试/运营/市场职责，保护本机配置、财务、发布产物。
- 新产品/重启/重大转向：提假设、验证机会，调研场景/用户/竞品/现产品；证据决定目标/问题/差异/非目标/最小验证及继续/调整/停止。资料汇总不进研发；发布后用市场反馈迭代。
- 已确认局部修复不重调研；读相关文件，沿用模式，最小改动修根因，不夹带重构。

## 事实来源与冲突

优先级：源码/Gradle > `docs/requirements/decisions/`（约束） > `docs/requirements/plans/`（非实现） > 根 `DESIGN.md`（现视觉；旧方向废弃） > `README.md`（须吻合实现） > `docs/collaboration/current-snapshot.md`（先复核） > `docs/design/assets/`（参考）/`docs/archive/`（历史）。冲突查实并说明，不静默改写。

## 架构与业务门槛

- 本地核算/记账不依赖云端；沿用 Kotlin/Fragment/XML/Material、SQLite（`DatabaseHelper`），不用 Room/Navigation Component/第二架构；记录只绑叶子分类。
- 业务/数据变更查 `docs/requirements/decisions/business_rules.md`、`DatabaseHelper`、调用页、模型/适配器；页面文案查代码/资源，视觉查根 DESIGN。共享底部选择器核对宿主回调（普通/重复记账）。
- AI 账单、账本/资产遵守 `2026-10-04-ai-record-tools.md`、`2026-09-26-ai-financial-tools.md`。模型仅建议已注册工具，写入须原生确认；查询/上下文复用/外发分别授权，复用校验并留可清除本机审计。自由文本不授权，不开放分类/预算/资产/账本管理。

## 构建、测试与运营安全

- 未获用户明确授权，不构建/测试/安装/真机/其他验证；授权限当次、限范围，不延伸到安装/真机。修改后不自动重跑；未授权全量只做指定/直接相关检查。
- 获授权先查 `docs/collaboration/skills/android-gradle-serial-verification.md` 和 `skills/` 专项；共享 `app/build/` 的 Gradle 任务串行。adb 仅限真机授权。
- 默认 Debug 构建 `:app:assembleEverydayDebug`（`assembleDevDebug`；`app/build/outputs/apk/debug/app-debug.apk`）；JVM 测试 `:app:testEverydayUnitTest`（`testDevDebugUnitTest`）。测试只用 Debug，默认 dev；重置数据库的设备测试仅 `:app:connectedVerificationDebugAndroidTest`（`.verification` 隔离），不得在日常包运行。
- dev `com.example.cardtally` / release `com.example.cardtally.release` 可并存，数据库/偏好隔离。release 仅当次明确授权构建/安装（`:app:assembleEverydayRelease` / `assembleDevRelease`；`app/build/outputs/apk/release/app-release.apk`），不得用于单测/设备/回归/真机。
- 签名由未跟踪 `keystore.properties` 提供 `storeFile`/`storePassword`/`keyAlias`/`keyPassword`；密钥库在仓库外，缺配置则 release 未签名。签名材料/`local.properties` 不入库；API Key、用户财务数据、设备信息不进源码/文档/截图/对外材料。

## 交付、文档与工具

- 交付前复读改动，核对决策/视觉/文档与实现，说明验证/未验证项。发布须用已验证产物并完成授权页面/设备验证。
- 对外只述源码/Gradle/决策/README 可证能力；核实本地存储、可选 MiniMax BYOK、AI、自动化、审计。不把计划当现状，不编造用户/定价/渠道/指标/目标/节奏/支持信息。
- 文档遵循[维护规则](docs/collaboration/document-rules.md)，模块/分册变更同步索引；禁用旧别名 `docs/agent-guide/*`、`docs/stitch-guidance/*`、`.sisyphus/*`、`design/stitch_extracted/*`。
- 通用开发流程可按适用的技能执行；本文件的业务、安全和授权规则优先，技能不扩大授权。技能要求的验证若未获本文件授权，不运行；交付注明未验证，不宣称通过。
- Graphify 可选作本地 Kotlin 导航，不替代源码/事实、不外发；不要求安装或改权限。
