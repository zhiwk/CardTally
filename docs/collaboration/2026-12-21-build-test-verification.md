# 2026-12-21 构建与测试验证记录

## 授权与范围

用户明确授权在当前 `master` 工作区编译并运行相关测试、记录并修复发现的问题，保留全部既有未提交改动。未提交、推送、发布正式版、签名 Release、上传 APK 或委派其他智能体。同一工作区 Gradle 全部串行执行；未发现 `heavy.cjs` 队列入口。

## 环境

- Linux，JDK Temurin `17.0.20.1`，Gradle Wrapper `8.13`（`gradle-8.13-bin.zip`，仓库校验和配置）。
- 当前构建环境已安装 `platforms;android-34`、`build-tools;34.0.0`、`platform-tools 37.0.1`。
- 主机资源：2 个逻辑 CPU、约 3.6 GiB 内存、约 23 GiB 可用磁盘。
- 设备/模拟器条件：`adb devices -l` 无连接设备；无硬件虚拟化设备；无 emulator、`system-images` 或 AVD 目录。
- 未接受新的 SDK 许可、未安装 emulator/system image、未上传文件、未操作任何日常 dev/release 数据。

## 执行摘要

| 命令 | 结果 | 说明 |
| --- | --- | --- |
| `./gradlew --no-daemon --no-parallel :app:assembleEverydayDebug --console=plain` | 修复后 `BUILD SUCCESSFUL`（1m 56s） | 首次编译发现 2 个生产代码编译错误，修复后复测通过 |
| `./gradlew --no-daemon --no-parallel :app:testEverydayUnitTest --console=plain` | `BUILD SUCCESSFUL`（46s） | 新 XML：59 个测试类文件、291 项、0 失败、0 错误、0 跳过 |
| `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebugAndroidTest --console=plain` | 修复后 `BUILD SUCCESSFUL`（1m 6s） | 首次测试源码编译发现 2 个测试契约错误，修复后测试 APK 产出 |
| `connectedVerificationDebugAndroidTest` | 未运行（环境阻塞） | 无连接设备；无 emulator/system-image/AVD 且无 KVM，禁止擅自接受新许可或安装新包 |

## 发现的问题与修复

### 1. 生产代码首次编译失败

首次 `:app:assembleEverydayDebug` 在 `:app:compileDevDebugKotlin` 失败：

- `app/src/main/java/com/example/cardtally/database/RecordWriteRepository.kt:120`
  - 错误：`Smart cast to 'kotlin.Long' is impossible, because 'assetId' is a mutable property that could be mutated concurrently.`
  - 原因：`record.assetId` 为可变属性，空值判断后直接再次读取无法稳定智能转换。
  - 修复：在删除事务内取局部不可变值 `val assetId = record.assetId`，后续统一使用该局部变量；不改变财务事务或余额回滚语义。
- `app/src/main/java/com/example/cardtally/util/RecordDeletionUi.kt:7-9`
  - 错误：`Extension property must have accessors or be abstract` 及后续语法错误。
  - 原因：扩展属性 getter 中误写 `is DatabaseHelper.RecordDeletionResult.Undoable`，缺少接收者 `this`。
  - 修复：改为 `this is DatabaseHelper.RecordDeletionResult.Undoable || this is DatabaseHelper.RecordDeletionResult.Deleted`，判定语义不变。

修复后串行重跑 `:app:assembleEverydayDebug` 成功。最终产物核对：

- 固定输出路径：`app/build/outputs/apk/debug/app-debug.apk`
- dev 变体原路径：`app/build/outputs/apk/dev/debug/app-debug.apk`
- 两文件大小均为 `28736500` 字节，SHA-256 均为 `37c98e10d58fcea3773e7a8e1f723863f5e41bd79b6f7b61a085d2841972290d`
- `aapt dump badging`：`package: name='com.example.cardtally' versionCode='5' versionName='0.0.5'`
- `apksigner verify --verbose`：验证通过（APK Signature Scheme v2）
- 产物写入时间：2026-12-21 16:39:34 +0800

### 2. 设备测试源码首次编译失败

首次 `:app:assembleVerificationDebugAndroidTest` 在 `:app:compileVerificationDebugAndroidTestKotlin` 失败：

- `app/src/androidTest/java/com/example/cardtally/CategoryEditorSheetTest.kt:92`
  - 错误：`Unresolved reference 'dismissNow'.`
  - 原因：测试调用了当前 Fragment 版本不存在的 `DialogFragment.dismissNow()`。
  - 修复：改用 `quick.dismiss()` 并调用 `activity.supportFragmentManager.executePendingTransactions()` 确保关闭完成；不对草稿写入断言降级。
- `app/src/androidTest/java/com/example/cardtally/StatisticsPeriodUiTest.kt:168`
  - 错误：`Unresolved reference 'requireView'.`
  - 原因：`currentStatistics(activity)` 已返回 `StatisticsFragment.requireView()` 得到的 `View`，测试又重复调用 `.requireView()`。
  - 修复：直接使用 `val root = currentStatistics(activity)`；保留原断言。

修复后串行重跑 `:app:assembleVerificationDebugAndroidTest` 成功，产出：

- 测试 APK：`app/build/outputs/apk/androidTest/verification/debug/app-verification-debug-androidTest.apk`（943009 字节，写入时间 2026-12-21 16:44:34 +0800）

## 测试结果

### JVM 单元测试

命令：`./gradlew --no-daemon --no-parallel :app:testEverydayUnitTest --console=plain`

结果：`BUILD SUCCESSFUL`；实际读取新生成 XML（`app/build/test-results/testDevDebugUnitTest/TEST-*.xml`）：

- 测试类文件：59
- 测试总数：291
- 失败：0
- 错误：0
- 跳过：0
- 最新 XML 时间：2026-12-21 16:40:29

报告路径：`app/build/test-results/testDevDebugUnitTest/`（Gradle HTML 报告对应 `app/build/reports/tests/testDevDebugUnitTest/`）。

### 验证 APK / 设备测试

- `compileVerificationDebugKotlin` 成功，`:app:assembleVerificationDebugAndroidTest` 成功产出测试 APK。
- 未执行 `:app:connectedVerificationDebugAndroidTest`，因此没有设备端用例通过/失败计数。
- 阻塞原因（已尝试环境确认）：
  - `adb devices -l` 无设备；
  - `sdkmanager --list_installed` 仅含 platform、build-tools、platform-tools，无 emulator 与 system image；
  - `$HOME/.android/avd` 不存在，无可用 AVD；
  - 无硬件虚拟化设备，且主机仅 2 核 / 约 3.6 GiB 内存；
  - 未擅自接受新许可、未下载/安装 emulator/system image、未上传或操作真实设备数据。

## 限制与未执行项

- 设备端隔离测试、真机 UI/交互验证、真实网络/AI 服务验证未执行；设备测试源码已确认可编译，但运行行为仍待有设备或可行模拟器环境后验证。
- 未运行 Release 构建、签名、发布、上传、提交或推送；未修改应用版本。
- 仓库内原有未提交改动全部保留；本轮仅修复上述 2 个生产编译错误与 2 个测试源码编译错误，并新增本验证记录。
- `scripts/write-build-info.ps1` 未运行（环境无 `pwsh`，且未授权临时交付/上传）。

## 2026-12-22 真机复测尝试（环境阻塞）

用户告知已连接真机并授权真机测试后，按隔离验证要求复查当前执行环境：

- 使用当前环境既有 adb（`Android Debug Bridge version 1.0.41`，Version `37.0.1-15733141`），未设置额外连接环境变量。
- 共享 adb 服务未重启、未杀进程。
- 连续多次执行 `adb devices` 均显示设备数为 0；未出现 `device` 或 `unauthorized` 条目。
- 未检测到 USB 设备、`adb mdns services` 无服务，本机无已配置无线连接记录。
- 无 emulator/system-image/AVD 或硬件虚拟化设备；未联网配对、未泄露或记录设备标识或网络地址、未上传。

因此本轮未运行 `:app:connectedVerificationDebugAndroidTest`，也无设备测试组 XML、通过或失败计数。优先组（`agent`、`record-db`、`session-recurring-db`、`backup-db`、`category-db`、`main-layout`、`asset-groups`、`record-sheets`、`ledger-db`）均待设备在当前环境可见并显示为 `device` 后串行执行。未修改生产/测试源码，未重跑或覆盖此前构建与 JVM 结果。

## 2026-12-22 真机首轮结果与 Espresso Android 17 兼容修复

用户侧 Windows 10 / PowerShell 5.1 / adb 37.0.3 已使用离线 V2 验证包在单台无线已授权 Android 17（SDK 37）设备上执行隔离测试（不外传设备标识）：

- 真机首轮 `runId=20261222-011949`：`agent` 组 19 项中 16 通过、3 失败、0 错误、0 跳过；其余 13 组 233 项尚未运行。
- 失败用例：
  - `AgentSendLifecycleTest.kt:541 recordWaitingBeforeFirstResponse_stopButtonCancelsWithoutWriteOrPlaceholder`
  - `AgentSendLifecycleTest.kt:593 recordPreviewStop_cancelsWithoutWriteOrFakeSuccess`
  - `AgentSendLifecycleTest.kt:672 recordConfirm_executesOnceRefreshesStatusAndStopAfterWriteKeepsReceipt`
- 实际错误：`java.lang.RuntimeException: java.lang.NoSuchMethodException: android.hardware.input.InputManager.getInstance []`，栈位于 `androidx.test.espresso.base.InputManagerEventInjectionStrategy.initialize(InputManagerEventInjectionStrategy.java:28)`，由 `androidx.test.espresso.Espresso.onView` 的输入事件注入策略触发。
- 根因：旧依赖 `androidx.test.espresso:espresso-core:3.5.1` 在 API 37 上仍通过声明反射调用已不存在的隐藏 `InputManager.getInstance()`。审计全部 Espresso 用法，涉及 `AgentSendLifecycleTest`、`AiNavigationStyleTest`、`LedgerMonthPagerTest`、`LedgerSetupFormTest`、`MainActivityThemeApplicationTest`、`RecordArchivedAssetEditTest` 的 `onView`、`ViewActions`、`ViewAssertions`、`RootMatchers`、`pressBack` 与自定义 `ViewAction`。
- 官方源码/字节码核对：Espresso `3.7.0` 的 `InputManagerEventInjectionStrategy.getInputManager()` 在 API >= 23 使用公开 `Context.getSystemService(InputManager.class)`，`getInstanceMethod` 仅为旧 API <23 保留且为惰性解析；实际构建测试 APK 的 `classes.dex` 中 `getInputManager` 仅编译为 `Context.getSystemService(Class)` 调用，旧 `getInstance` 路径不再在 Android 17 执行。`injectInputEvent` 仍为该官方稳定版内部的反射调用，未修改手机隐藏 API 设置、未跳过/削弱任何断言或交互。
- 最小修复：`app/build.gradle` 测试依赖升级为 `androidx.test.ext:junit:1.3.0` 与 `androidx.test.espresso:espresso-core:3.7.0`；Gradle `verificationDebugAndroidTestRuntimeClasspath` 实际解析为 `androidx.test.espresso:espresso-core:3.7.0`、`androidx.test.ext:junit:1.3.0`、`androidx.test:core:1.7.0`、`androidx.test:runner:1.7.0`、`androidx.test:monitor:1.8.0`，无旧 Espresso 3.5.1 残留。未修改业务代码，未重编译/改动日常 dev/release 正式包。
- 修复后串行构建成功：
  - `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`（17s，UP-TO-DATE）
  - `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebugAndroidTest --console=plain`（1m 4s）
  - App APK 仍为 `com.example.cardtally.verification` `0.0.5/5`，SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62`
  - Test APK 更新为 `com.example.cardtally.verification.test`，`InputManagerEventInjectionStrategy` 已包含 3.7.0 路径，SHA-256 `c7094d5d68f7283b02571929d5072308469ec5cbebfa1575801add7304ee7cea`
  - 两 APK 证书仍一致（Android Debug 证书 SHA-256 `558b2bf4fa716a7ac362c9cb34bd2b0cc87d08176fb50c6a70508bd48617c01e`），instrumentation runner `androidx.test.runner.AndroidJUnitRunner`，target `com.example.cardtally.verification`
- V3 离线验证包已重新打包（复用 V2 已修复脚本和分组清单，更新测试 APK 与哈希/说明），并按当次授权通过 Litterbox `time=1h` 仅上传验证 ZIP，回下载校验字节一致；链接与临时过期时间不写入仓库。未提交、未发布正式版本。
- 验证边界：服务器端未连接设备，尚未在真机重跑修复后的 3 个失败用例、其余 13 组 233 项或全量 252 项；Android 17 SDK 37 真机复测需使用 V3 包继续执行并回传本轮 `results\<runId>\summary.txt`、`summary.json`、`failures.txt` 及失败组日志。

## 2026-12-22 V3 真机两轮与确认弹窗等待修复（V4）

用户侧同一 Android 17 / SDK 37 设备使用 V3 包连续运行 `agent` 组，原 `InputManager.getInstance` 错误已消失；两轮均为 19 项中 17 通过、2 失败、0 错误、0 跳过，其他 13 组 233 项未跑：

- 轮次 `20261222-012833`：`AgentSendLifecycleTest.kt:672`（`recordConfirm_executesOnceRefreshesStatusAndStopAfterWriteKeepsReceipt`）的 `perform(click())` 与 `:593`（`recordPreviewStop_cancelsWithoutWriteOrFakeSuccess`）的 `check(matches(isDisplayed()))` 均报 `RootViewWithoutFocusException`（10 秒），错误根为 Activity 窗口 `layout-params-type=1 has-window-focus=false`；结束后外部桌面可见。
- 轮次 `20261222-013154`：`:672` 的 `perform` 返回，但 `:674` 的 `doesNotExist()` 失败，仍存在 `MaterialButton android.R.id.button1`（文本“确认执行”）且可见/启用/`has-window-focus=true`；`:593` 仍报 Activity 根无焦点 10 秒；结束后桌面可见。
- 证据与推断分开：
  - 已证实：失败只出现在 `AgentSendLifecycleTest` 的确认弹窗交互；源码中 `review()` 有 `if (dialog?.isShowing == true) return` 防重复弹窗（`AiRecordAssistant.kt:204-215`），正按钮监听调用 `confirm(plan)`（`:212-213`），`confirm()` 先消费 pending、关闭并清空 dialog、调用 `onPending(null)` 再确认/执行一次（`:218-236`），`finish()` 再次清理 dialog（`:289-297`）；未发现财务事务或业务状态错误证据。`AgentFragment.stopActiveStreamByUser` 通过 `requestLifecycle.cancelAndReset()` 取消句柄，触发 `AiRecordAssistant.cancel()` 关闭预览并记录 cancelled；ActivityScenario `use` 关闭时 `onPause/onDestroyView` 走同一停止路径。
  - 已核实 Espresso 3.7.0 源码：`RootMatchers.DEFAULT` 仅把“有窗口焦点的 dialog”或“当前 Activity 的 subwindow”本身作为候选，`RootViewPicker.waitForRootToBeReady` 选定根后最多等待 10 秒焦点；若焦点建立慢于 root 选择，默认 matcher 会选中无焦点的 Activity 根（dialog 显示时 Activity 根失去焦点），从而 10 秒超时，这与两轮 `:593` 及首轮 `:672` 的 `layout-params-type=1 has-window-focus=false` 相符。
  - 推断（需 V4 真机确认）：第二轮 `:672` 返回但 `:674` 仍见带焦点确认按钮，可能是 Espresso 输入注入/窗口焦点时序或弹窗交互未按预期生效；因无法在服务器连接设备，未将该次失败直接归因于外部干扰、业务错误或对 `:593` 的级联。
- 最小测试修复（仅 `AgentSendLifecycleTest.kt`，未改业务/财务写入/正式包，未改手机隐藏 API，未降低任何断言）：
  - 新增 `waitForActivityWindowFocus`，在 `withAgentScenario` 入口有界等待 Activity 真实窗口焦点。
  - 新增基于 `WindowInspectorCompat.getGlobalWindowViews()` 的确认弹窗辅助：按实际窗口树查找唯一 `android.R.id.button1` 且文本为 `ai_record_confirm` 的正按钮；以 25ms 轮询实际 `hasWindowFocus/isAttachedToWindow/isLayoutRequested/button isShown/isEnabled/isLaidOut/尺寸` 等状态，有界等待对话框真正获得焦点并拒绝重复弹窗；点击使用真实按钮 `performClick()`，不调用 `confirm`/不代关 dialog；点击后按实际 UI 状态有界等待确认窗消失、旧根脱离窗口并断言；取消路径（`forceStopForTest`）同样等待关闭；迟到回调路径断言无确认弹窗。
  - 超时诊断仅含窗口数量、按钮数量、焦点/布局/尺寸等 UI 状态，不含账号、金额、设备标识或其他敏感内容。
- V4 修复后串行重建（未改动业务代码）：`:app:assembleVerificationDebug`（17s，UP-TO-DATE）与 `:app:assembleVerificationDebugAndroidTest`（39s，BUILD SUCCESSFUL）均成功；App APK 仍为 `com.example.cardtally.verification` `0.0.5/5`、SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62`；新 Test APK SHA-256 `90ed743d5956473049a698f3191983c695a958e107934896af61d6cc76844b61`；两 APK 证书仍一致，runner/target 不变。
- V4 离线包（复用 V3 的 PS5.1 脚本与 14 组 252 项分组清单，更新测试 APK/哈希/说明）已生成：ZIP SHA-256 `adb113be50d287270c4983f92419cf18a32d22d37b7b449fc8d1b2663d4a7983`；按当次授权 Litterbox `time=1h` 上传并回下载校验字节一致；链接与临时过期时间不落库。
- 验证边界：V4 修复后尚未在 Android 17 真机复测 `:593`、`:672` 两用例，也未执行其余 13 组 233 项或全量 252 项；需使用 V4 包复测并回传失败日志。未修改财务写入逻辑；若后续需要改变写入/审计语义应另行独立复核。

## 2026-12-22 V4 真机首组结果与 LedgerSetup 弹窗焦点修复（V5）

用户侧 V4 真机 `runId=20261222-014958`（Android 17）已运行前三组：

- `agent`：19/19（19.3s，前轮两弹窗用例通过）
- `amount-render`：10/10（7s）
- `ledger-form`：7/8；唯一失败 `LedgerSetupFormTest.togglingAssetGroupMode_hidesTheWholeRowAndKeepsTheSameGroup`，旧行号 `:207` 的 `onView(withText(selectedName)).perform(click())` 报 `RootViewWithoutFocusException`（10 秒），错误根为 `type=1 BASE_APPLICATION has-window-focus=false sim=state=always_hidden`；同文件前一项 `groupRow_handlesLongNamesAt320dpWithoutLosingTheEntry` 及后续独立组等用例均通过。
- 合计 36 通过、1 失败、0 错误、0 跳过，其余 215 项未跑（服务器侧无连接设备）。

证据与定位（区分证据/推断）：

- 已证实：`LedgerSetupFormTest` 该用例在点击 `ledger_setup_group_row` 后，`LedgerSetupFragment.openGroupPicker()` 创建 `BottomSheetDialog(requireContext())` 并以 `setContentView` + `show()` 显示；测试随后立即使用默认 root 的 `onView(withText(selectedName)).perform(click())`，没有等待对话框窗口建立焦点。同方法后续 `:226/:227/:232` 的 `onView` 同样以默认 root 访问 `MaterialAlertDialogBuilder` 的放弃修改弹窗；`LedgerSetupFragment` 的 `onDestroyView` 会关闭 `activePicker` 与 `discardDialog`。
- 已证实：Espresso 3.7.0 的 `RootMatchers.DEFAULT` 对 dialog 分支要求 `withDecorView(hasWindowFocus())`，`RootViewPicker` 选定根后最多等待 10 秒焦点；当 BottomSheet/AlertDialog 已显示但焦点尚未稳定时，默认 matcher 可选中无焦点的 Activity 根（`type=1 BASE_APPLICATION`），Activity 因对话框获得焦点而 `has-window-focus=false`，与本次 `sim=state=always_hidden` 的 Activity 根失败吻合。
- 推断（待 V5 真机确认）：修复后明确绑定目标窗口并在其真正取得焦点后继续使用 Espresso 真实触摸点击应消除该 root 选择/焦点时序失败；未将本次失败归因于外部抢焦，也未据此假定其他业务问题。
- 后续组同模式核对（静态）：`RecordArchivedAssetEditTest`（`record-db` 组）的 `:213` 删除确认和 `:280-281` 归档编辑警告/返回按钮同样以默认 root 的 `onView` 访问 `AlertDialog`，有确证同模式风险，已同修；`MainActivityThemeApplicationTest` 已显式 `inRoot(RootMatchers.isPlatformPopup())`，`LedgerMonthPagerTest`/`AiNavigationStyleTest` 的 `onView` 目标都在 Activity 根窗口，未发现同模式证据，保持不动。

V5 最小测试修复（未改生产/财务/正式包，未改隐藏 API，所有业务断言保留）：

- 新增 `app/src/androidTest/java/com/example/cardtally/testing/WindowFocusWait.kt:56-112`：基于 `WindowInspectorCompat.getGlobalWindowViews()` 扫描真实已挂载窗口，按文本定位唯一可见目标视图，25ms 条件轮询（10s 上限）等待其窗口 `hasWindowFocus`/已挂载/布局完成/视图已布局，超时仅输出窗口数、匹配数、焦点/布局/尺寸等无敏感信息；另提供有界等待旧窗口根脱离/关闭。
- `LedgerSetupFormTest.kt:199-285`：`togglingAssetGroupMode...` 入口等待 Activity 窗口焦点；BottomSheet 选项先等待目标窗口焦点稳定，再以 `inRoot(RootMatchers.withDecorView(sameInstance(picker.root)))` 精确限定目标窗口并继续使用 Espresso `perform(click())` 真实触摸点击；点击后等待 picker 关闭；放弃修改弹窗标题用精确 root 断言显示，继续编辑按钮用精确 root 的真实 Espresso 点击，随后等待关闭；第二次弹窗标题同样精确 root 断言；场景关闭后确认最终弹窗脱离。未手工 dismiss 弹窗、未调用业务方法、未使用盲 sleep。
- `RecordArchivedAssetEditTest.kt:216-222,288-298`：删除确认按钮和归档提示/返回按钮改用同一 helper 等待目标弹窗焦点并用精确 root 的 Espresso 断言/真实触摸点击，点击后等待窗口关闭。
- V5 串行构建（未改业务代码）：`./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`（19s，UP-TO-DATE）与 `:app:assembleVerificationDebugAndroidTest --console=plain`（33s，BUILD SUCCESSFUL）均成功；App APK 仍为 `com.example.cardtally.verification` `0.0.5/5`、SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62`；新 Test APK SHA-256 `8a583fd68e29326ab463290534cb0dca47d227eda7cd3106481b12d5baa2ca93`；证书仍一致，runner/target 不变。
- V5 离线验证包复用原 PS5.1 脚本与 14 组 252 项分组清单，更新测试 APK/哈希/说明：ZIP SHA-256 `098a46e476bd8765a0a6826eb32c57f5d7d9186ab6177b59e9f0347bcdd26cfd`；按当次授权 Litterbox `time=1h` 上传并回下载校验字节一致；链接与临时过期时间不落库。
- 验证边界：V5 修复后尚未在 Android 17 真机复测 `ledger-form` 失败用例与 `RecordArchivedAssetEditTest`，也未运行其余组至全量 252 项；需继续使用 V5 包并回传 `results\<runId>\summary.txt`、`summary.json`、`failures.txt` 及失败组日志。未修改财务写入/审计语义。

## 2026-12-22 V5 真机结果与 BottomSheet 入场动画修复（V6）

用户侧 V5 真机 `runId=20261222-015847`（Android 17）结果：`agent 19/19`、`amount-render 10/10`、`ledger-form 7/8`，合计 36 通过、1 失败、0 错误、0 跳过，215 项未跑；原 `RootViewWithoutFocusException` 已消失。

- 唯一失败：`LedgerSetupFormTest.togglingAssetGroupMode_hidesTheWholeRowAndKeepsTheSameGroup`，`:223` 断言 `expected 资产组 · ZzVerificationLedger but was 主资产组`。点击选择器后弹窗已关闭，但当前组仍是主资产组。
- 证据：
  - 测试先 `databaseHelper.createLedgerInAssetGroup(syntheticLedgerName, null)` 创建独立组；`LedgerSetupFragment.kt:309-345` 用 `databaseHelper.getAssetGroups()` 创建 `BottomSheetDialog`，`AssetGroupPickerAdapter.kt:39-60` 用 `group.rootLedgerId` 绑定选择回调；`LedgerSetupFragment.kt:336-341` 的 `onSelected` 更新 `selectedGroupRootId/useExistingGroup`、调用 `renderGroupState()` 并 `dialog.dismiss()`；`renderGroupState()` 按 root id 保留所选组并在独立/现有模式间保留 `selectedGroupRootId`。源码中未发现组创建、列表 ID、回调绑定或切换模式状态链错误。
  - Material3 `BottomSheetDialog` 使用 `Animation.Material3.BottomSheetDialog`，其中 `windowEnterAnimation=@anim/m3_bottom_sheet_slide_in`（`fromYDelta=20%p`，`m3_sys_motion_duration_medium4=400ms`）。V5 的 `WindowFocusWait` 只等待窗口焦点/布局稳定便返回，未等待 window Surface 入场动画完成；真实触摸坐标按最终布局计算，动画尚未结束时可能落到遮罩或相邻的首行（主资产组），造成弹窗关闭但未选择合成组，或选择到主组。
  - 推断（待 V6 真机确认）：这是本轮失败的时序根因；未假定外部抢焦、无业务/财务写入或迁移问题。
- V6 测试修复（仅测试 helper，不修改生产界面/业务/财务/正式包）：
  - `app/src/androidTest/java/com/example/cardtally/testing/WindowFocusWait.kt:54-87,99-141`：从目标窗口实际 `WindowManager.LayoutParams.windowAnimations` 样式解析 `windowEnterAnimation`，计算动画时长并按系统 `ANIMATOR_DURATION_SCALE` 缩放，使用有界条件轮询同时等待真实焦点、窗口挂载、布局稳定及入场动画时间窗结束后才返回精确目标窗口；诊断仍只含窗口/焦点/布局/尺寸/动画等待状态，无敏感信息。
  - `LedgerSetupFormTest`/`RecordArchivedAssetEditTest` 继续使用精确 root 的 Espresso 真实触摸与全部原业务断言，不手工关闭弹窗、不直接调用业务方法、不用固定盲 sleep。
- V6 临时执行器新增可选 `-ContinueOnTestFailure`：仅在已完成整组且预期计数/类集合完整、无错误/跳过/缺失/异常协议/超时/断线的普通断言失败（`TEST_FAILURES`）时保留失败计数继续后续组；任何 `TEST_ERRORS`、跳过、计数/类缺失、超时、断线、ADB/安装/隔离/协议错误仍立即停止；最终有任何失败仍为 FAIL 和非零退出码；finally 仍只清理 verification 包进程并恢复屏幕超时。README 与分组清单同步，预期仍为 14 组 252 项。
- V6 串行构建（未改业务代码）：`:app:assembleVerificationDebug`（16s，UP-TO-DATE）与 `:app:assembleVerificationDebugAndroidTest`（25s，BUILD SUCCESSFUL）成功；App APK 仍为 `com.example.cardtally.verification` `0.0.5/5`、SHA-256 `e165bd6d3279d07c3136d8a2da27b4ad79b963b53316c3a3f2815f696f03af62`；新 Test APK SHA-256 `19031163cd57f410a27ef72e76d9cab6524ec194f88894c08253c8d462a00759`；证书一致，runner/target 不变；PS5.1 脚本 SHA-256 `b5abfd476c15a063d03e1d5b6d0b866b3958d870a50937a35360cd86bdfda7bb`。
- V6 离线包复用原 PS5.1 脚本框架与 14 组 252 项清单并更新校验/说明，ZIP SHA-256 `ffcbffcdeb8d596d386add8bed993b77e81365c990573648ece287fdccdbd529`；按当次授权 Litterbox `time=1h` 上传并回下载校验一致；链接不落库。
- 验证边界：V6 尚未真机复测 `ledger-form` 用例及后续组；需使用 V6 包继续全量 252 项（可带 `-ContinueOnTestFailure` 收集已完成整组断言失败后继续，但最终仍 FAIL）。未修改财务写入/迁移或生产界面。

## 2026-12-22 V6 真机结果、三个失败/超时定位与 V7 修复

用户侧 V6 真机 `runId=20261222-020853`（Android 17）结果：前三组 37 项全过（`agent 19/19`、`amount-render 10/10`、`ledger-form 8/8`，V6 的 BottomSheet 入场动画等待修复使 `LedgerSetupFormTest` 通过）；随后 `main-layout` 在 60.19s 整组超时，仅完成 7/33（5 通过、2 失败，0 错误、0 跳过），`current=8` 的 `AssetRecordsRefreshTest` 已开始但未结束，其余 10 组未跑。

### 失败 1：`AiNavigationStyleTest.settingsPreserveBothIndependentChoicesAcrossRecreation`（`AiNavigationStyleTest.kt:171`）

- 失败断言：`val first = ...findViewHolderForAdapterPosition(0).itemView; assertTrue(first.performAccessibilityAction(R.id.action_navigation_order_down, null))` 返回 false。
- 源码/字节码证据：`BottomNavigationOrderAdapter.kt:85-107` 原在 `onCreateViewHolder` 中通过 `ViewCompat.setAccessibilityDelegate` 安装读屏上移/下移动作；RecyclerView 1.3.1 的 `RecyclerView$Recycler.addViewHolderToRecycledViewPool` 在回收时调用 `ViewCompat.setAccessibilityDelegate(itemView, originalDelegate)`，当未保存过原始 delegate 时会将其清空；被回收的 holder 复用时不会再次调用 `onCreateViewHolder`，动作因此丢失。拖动/重置后 `findViewHolderForAdapterPosition(0)` 拿到的 holder 上已无自定义动作，`View.performAccessibilityAction` 走默认实现返回 false。按业务/设计决策（`DESIGN.md:245`、`README.md:35`）读屏上移/下移是既有要求，属于**产品无障碍缺陷**，不是测试过期，原断言有效。
- V7 最小修复：仅改 `app/src/main/java/com/example/cardtally/adapter/BottomNavigationOrderAdapter.kt`，将读屏 delegate 绑定提取为 `bindAccessibilityActions(holder)`，在每次 `onBindViewHolder` 调用；保留上移/下移动作、回调与触控拖拽逻辑不变，`AiNavigationStyleTest` 原断言和真实触摸路径不变。

### 失败 2：`AssetHistoryAdapterTest.mixedHistoryKeepsBillNavigationAndExcludesBalanceEventsFromDailyTotals`（`:59`）

- 期望 `支出：¥0.00  收入：¥20.00`，实际 `支出：¥20.00  收入：¥0.00`。
- 源码/业务规则证据：测试构造 `Record(id=42, date="2026-11-01", category="餐饮", amount=20.0, ...)` 未指定 `type`；`Record.kt` 默认 `type=0`（支出），`DateGroupAdapter.DateHeaderViewHolder` 按 `type==0` 求和为支出、`type==1` 为收入，`AssetHistoryAdapter` 仅过滤 `AssetHistoryEntry.Balance` 不参与日汇总。实际支出 20 / 收入 0 与业务方向一致；原断言把默认支出 fixture 当成收入，属于**测试数据/期望过期**，产品无需修复。
- V7 最小修复：测试 fixture 显式 `type = 0` 并改断言为 `支出 20.0 / 收入 0.0`，保留余额事件不计入日汇总、账单账本归属和详情点击断言。核对 `AssetFlowDisplay`/`AssetHistoryAdapter` 的新增转账与收支测试符合 `business_rules.md` 第 9 节（转账转出扣金额+手续费、转入只加金额、手续费仅转账且中性色、未知账户回退），不改生产财务逻辑。

### 超时 3：`AssetRecordsRefreshTest.editedAnchorMovedOutOfRestoredRangeFallsBackAndRemainsReachableOnce` 单例 180 秒不结束

- 用户单例证据：单独运行 180 秒仍无完成、仅 `STATUS_CODE:1`；始终前台亮屏无锁，账户详情显示 `Flow fixture wallet` 余额 `675.00`，列表首屏为初始余额 `+1000.00`（2026-12-22）及 `2026-08-25 -25`、`24 -24` 等，随后静止无 loading；进程存活无 ANR/crash，约 6 秒后应用日志停止，系统每分钟报告 `Choreographer still have 1 traversal callbacks`，无 Java 栈；已 force-stop。由此排除“仅组预算不足导致第 8 项没跑完”的解释。
- 根因证据（生产布局缺陷）：`app/src/main/java/com/example/cardtally/adapter/RecordRowLayoutController.kt:66-126` 的 `applyForWidth` 由 `OnGlobalLayoutListener` 每次布局回调触发，却在末尾**无条件**调用 `row.requestLayout()` 和 `card.requestLayout()`。每次布局后再次请求布局，形成持续 Choreographer traversal 与持续同步屏障，使测试 `Instrumentation.waitForIdleSync()` 无法等到主线程空闲而永久阻塞（UI 画面保持不变，无输入事件故不触发 ANR）。同目录 `EntryAmountLayoutController.kt:121-124` 已有“仅 changed 时才 requestLayout，否则 global-layout 回调会无限重复”的同类修复与注释，`RecordRowLayoutController` 遗漏了该守卫。该缺陷影响所有实际挂载窗口的账单/资产流水行，`AssetRecordsRefreshTest` 首次进入 Activity 列表即触发。
- V7 根因修复：仅改 `RecordRowLayoutController.kt`，为 `applyForWidth` 增加 `isApplying` 防重入与变更检测：只在自动字号范围、名称文本属性、金额容器/宽度/可见性实际变化时设置并仅在该次请求布局；保留原金额内联/换行规则、最小字号和名称两行约束，不改数据准备、分页、锚点或财务写入。原测试断言全部保留。
- V7 诊断增强（测试侧）：新增 `app/src/androidTest/java/com/example/cardtally/testing/TestStageWatchdog.kt` 并在 `AssetRecordsRefreshTest` 三个用例中按阶段标记；守护线程在任一阶段超过 30 秒时向 logcat 标签 `CardTallyTestWatchdog` 输出固定阶段名及主线程/用例线程的类、方法、文件、行号栈帧（不含视图文本、fixture 值或异常消息），结束 `close()` 中断清理；未新增盲 sleep 或业务调用。单例命令与 logcat 过滤方式见 V7 离线包 README。

### 超时预算与排查分组选择

- V7 将临时离线脚本与仓库 `scripts/verification-device-groups.ps1` / `scripts/run-android-verification.ps1` 的默认组超时由 60 秒调至 120 秒，并按规模设置上限：`main-layout` 300 秒，`record-layout`/`screen-state`/`asset-groups`/`category-db` 150 秒，`record-db`/`session-recurring-db` 210 秒，`backup-db` 360 秒；设备总超时由 15 分钟调至 40 分钟（等于各组上限之和，仍为有界安全停止）。该调整不替代上述根因修复。
- 临时 PS5.1 脚本新增可选 `-Groups`：仅接受 `device-groups.json` 中的精确组名（不支持任意类/方法名）；默认仍完整运行 14 组 252 项并仅在完整通过时返回 `PASS`。子集运行返回 `result=SUBSET_PASS`（不冒充 `PASS`），summary 记录 `scope=subset`、`fullVerification=false`、`fullSuiteExpectedTotal=252`、`selectedGroups`，控制台明确标记 subset；任何失败仍 `FAIL` 并非零退出。保留 `-ContinueOnTestFailure` 的既有受限语义与安全清理。

### V7 串行构建与离线包

- `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`：`BUILD SUCCESSFUL`（28s）。
- `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebugAndroidTest --console=plain`：`BUILD SUCCESSFUL`（38s）。
- App APK：`com.example.cardtally.verification` `0.0.5/5`，24372408 字节，SHA-256 `0e0ccf24b682c80bc09c6335db72d8e31c87283e3d219bbbb22bf72988c9219c`。
- Test APK：`com.example.cardtally.verification.test`，1128546 字节，SHA-256 `8ec86e3b5d76eaa92429be6c552083d98f58e9d0e972cd8196c60a0f27262912`。
- 两 APK 证书 SHA-256 均为 `558b2bf4fa716a7ac362c9cb34bd2b0cc87d08176fb50c6a70508bd48617c01e`，runner `androidx.test.runner.AndroidJUnitRunner`、target `com.example.cardtally.verification` 不变；PS5.1 脚本静态检查 ASCII、仅 `$script:` 冒号变量、无 `$PID`/PS7 语法。
- V7 离线包含更新后的双 APK、PS5.1 脚本 SHA-256 `61e2ed62c228076344e1d840a7c011fa1e386cd3ae0aa4f10432d2b36ff6834f`、14 组 252 项清单 SHA-256 `32090a2f0ebaaf1794a849cd2ed0ff8da52d017a074bfb4844850b6210c00377`（含新超时与 APK 哈希）及说明 SHA-256 `c88d06500eb19788be5d101473154014d545bee151621ae4170f92f412b3261f`；ZIP SHA-256 `822a8d37d5565346f1fbb5d795ceaee535160d606bfe0a1bedb86497bbe926aa`，按当次授权 Litterbox `time=1h` 仅上传 V7 ZIP 并回下载校验字节一致；链接与临时时间不落库。V1–V6 ZIP 保留未改。
- 验证边界：服务器无连接设备，V7 尚未真机复测三项修复及全量 252 项；需用 V7 包执行并回传 `summary.txt`/`summary.json`/`failures.txt`/失败组日志（若阻塞则含 `CardTallyTestWatchdog` logcat）。未修改财务写入/迁移，未提交或发布。

## 2026-12-22 V7 真机结果、V7.1 脚本修订与 V8 根因修复

### V7 真机两轮（非重叠合计 80 完成 / 78 通过 / 2 失败 / 172 未完成）

- V7 轮次 `runId=20261222-022910`（本地同修 V7.1 脚本）：`agent 19/19`、`amount-render 10/10`、`ledger-form 8/8`；`main-layout` 前 7 项全部通过（V7 修复的 `AiNavigationStyleTest` 与 `AssetHistoryAdapterTest` 两个旧断言已通过），第 8 项 `AssetRecordsRefreshTest.editedAnchorMovedOutOfRestoredRangeFallsBackAndRemainsReachableOnce` 仅 `STATUS_CODE:1`，整组 300.26s 超时。经本地复核 `summary.json`：seen=44、passed=44、failed=0、errors=0、skipped=0、passedGroups=3；此前 `passed=42` 为消息误抄，脚本汇总逻辑无问题，不修改计数逻辑。该轮 208 项未完成；V7 logcat 全缓冲无 `CardTallyTestWatchdog/TestWatchdog`，stderr 空。
- V7 子集轮次 `runId=20261222-023719`：seen=36/182、passed=34、failed=2；`asset-groups` 前 8 项 7 过 1 败，第 8 项 `AssetBalanceHistoryTest.multiPageBatchRestoreUsesRequestedLimitAndContinuesWithoutGaps:138` 断言 `expected null but was AssetHistoryCursor(date=2026-08-02, kind=0, orderKey=1, tieKey=2)`；第 9 项 `AssetBalanceHistoryTest.mixedPagingHasNoGapsDuplicatesOrLedgerScopeLost` 开始后全组 150s 超时，后续未跑。`record-layout` 11/12：`QuickRecordLayoutTest.transferCard_resizesWithTheAvailableHeightWithoutClippingAccounts:306` `AssertionError: account content must stay vertically scrollable`；`record-sheets` 5/5、`screen-state` 11/11。两轮非重叠合计：80 完成、78 通过、2 失败、172 未完成。

### V8 根因证据与最小修复

1. **`AssetRecordsRefreshTest` 超时：布局回调仍持续请求布局**
   - V7 的 `RecordRowLayoutController.applyForWidth` 虽只在 changed 时调用 `requestLayout()`，但 `measureNaturalWidth(amount)` 仍在每次布局回调中执行 `amount.maxLines = 1` 后恢复，以测量单行宽度。
   - 对照 AOSP Android 17 `TextView.java:6173-6179`：`setMaxLines(int)` 无条件执行 `requestLayout(); invalidate();`。因此 `OnGlobalLayoutListener` 每次布局修改 `maxLines` 又触发下一次布局，持续 traversal/同步屏障使 `waitForIdleSync()` 无法完成；这也说明 V7 布局改动不足，不能继续把 V7 的 changed 守卫当作根因已消除。
   - V8 仅修改生产展示代码 `app/src/main/java/com/example/cardtally/adapter/RecordRowLayoutController.kt`：`measureNaturalWidth` 改用复制自 `amount.paint` 的 `TextPaint`（固定到捕获的基础 `amountBaseSizePx`）测量文本宽度并加 `compoundPaddingLeft/Right`，不再修改附加中的 TextView 属性；原内联/换行、最小字号、名称两行及全部断言保留。
2. **资产流水混合分页/游标：SQLite 复合查询无类型亲和性 + rawQuery 全字符串绑定**
   - `AssetHistoryRepository.queryPage` 的 `UNION ALL` 子查询列 `kind`、`order_key`、`tie_key` 为表达式/复合查询列；Android `rawQuery` 的 `selectionArgs` 均按 TEXT 绑定。SQLite 比较时无亲和性列直接使用存储类排序，任何 INTEGER 都小于 TEXT，导致 `kind < '0'` 对整数 0/1 恒真，同日记录在续页被重复返回、游标不前进；修复若只转 kind 而保留其他字符串绑定还会在 `order_key`/`tie_key` 比较中跳过同日同 kind 后续行。
   - 该问题与 `AssetRecordsRefreshTest` 的分页/恢复断言相关（续页重复会破坏行数/去重与分页前进），也直接解释了 `AssetBalanceHistoryTest :138` 的剩余游标非空及 `mixedPaging...` 的无限 `do/while` 超时。V8 仅修改只读查询 SQL：对 `kind`、`order_key`、`tie_key` 的 WHERE 比较两侧显式 `CAST(... AS INTEGER)`，保持原 `date DESC, kind DESC, order_key ASC, tie_key ASC` 排序、`LIMIT+1` 游标和账本/资产范围逻辑不变；不修改财务写入、余额、表结构或迁移。
   - 测试侧在 `AssetBalanceHistoryTest.mixedPaging...` 增加显式游标严格前进/有限页失败断言，并把 `AssetRecordsRefreshTest` 分页保护循环改为超界时断言失败，避免循环截断掩盖漏数；原有完整序列、去重、账本隔离及余额事件断言全部保留。浏览器外使用本地 SQLite 对带 CAST 谓词与测试数据结构模拟验证：8 项分页 3+3+2 末页 nextCursor=null 且与完整序列一致；混合 6 项分页 2+2+2 无重复无缺口。
3. **`QuickRecordLayoutTest` `isScrollContainer` 断言：Android 14+ 依赖挂载状态**
   - `view_record_transfer_accounts.xml` 已声明 `NestedScrollView` 与 `android:isScrollContainer="true"`。Android 14/17 `View.isScrollContainer()` 返回 `PFLAG_SCROLL_CONTAINER_ADDED`，该标志只在已挂载窗口（`dispatchAttachedToWindow`）或 `setScrollContainer()` 时设置；本用例在脱离窗口的 `FrameLayout` 中 inflation/measure/layout，故返回 false，并非布局缺陷。
   - V8 仅调整该脱离窗口测试的断言为实际布局后的垂直可滚动性 `scroll.canScrollVertically(1) || scroll.canScrollVertically(-1)`；布局规则、挂载窗口用例的 `isScrollContainer` 断言及设计约束不变。
4. **V7 watchdog 生命周期/通道复盘与 V8 文件诊断**
   - V7 `TestStageWatchdog` 仅在测试方法体 `use` 内启动（晚于 `@Before`、早于 `@After` 前结束），仅写 logcat（易被覆盖/过滤），按阶段首次超时触发且阶段更新会重置阶段计时，无法覆盖 `@Before`/`@After` 清理阻塞或持续阶段刷新。V7 无 logcat 不能证明未进入用例。
   - V8 新增 `app/src/androidTest/java/com/example/cardtally/testing/TestLifecycleDiagnostics.kt`：JUnit `@Rule` 包裹完整 `@Before`→测试→`@After` 生命周期，在 `@Before` 之前启动独立 daemon 定时线程；按固定绝对阈值（10/20/30/60/90/120/180/240s，之后每 60s，不因阶段更新推迟）抓取 main、test/instrumentation 及相关 instrumentation 线程栈到隔离 verification app 私有文件 `files/test-diagnostics/asset-records-refresh.log`（`targetContext.filesDir` 下，512 KiB 上限循环裁剪），关键阶段（setup/DB、launch、fragment commitNow/commit、onActivity posted/main-start/main-done/returned、waitForIdleSync 前后、DB 更新/删除、分页循环、清理）立即同步落盘；只含固定阶段名、耗时、类/方法/文件/行号栈帧，不含界面文本、fixture 值、异常消息或设备标识；`force-stop` 后文件仍在，应用 verification debug manifest `android:debuggable=true` 可 `run-as` 读取。未使用 `sendStatus`，避免污染测试协议/计数。
   - V8 单例命令与 `run-as` 读取方式写入离线包 README；无需清空或依赖 logcat。

### V8 串行构建与交付

- `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`：`BUILD SUCCESSFUL`（26s）。
- `./gradlew --no-daemon --no-parallel :app:assembleVerificationDebugAndroidTest --console=plain`：最终 `BUILD SUCCESSFUL`（26s；首次测试源码编译暴露新 `TestLifecycleDiagnosticsRule` internal 可见性错误，已修正为 public class 后成功）。
- App APK：`com.example.cardtally.verification` `0.0.5/5`，24372444 字节，SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`。
- Test APK：`com.example.cardtally.verification.test`，1222053 字节，SHA-256 `1f63935d520b6d192b609c39de8488b0539611feb56ed6b2ef5a5e49534b9a51`。
- 两 APK 证书 SHA-256 仍为 `558b2bf4fa716a7ac362c9cb34bd2b0cc87d08176fb50c6a70508bd48617c01e`，runner `androidx.test.runner.AndroidJUnitRunner`、target `com.example.cardtally.verification` 不变；verification app manifest `android:debuggable=true`。
- V8 离线包沿用 V7.1 修正的 PS5.1 脚本（SHA-256 `eca1fee207180423e8f0f5bc4be7c2388be0d4d21c3e4384bed037ecf040f639`，`$suiteGroups`/`-Groups`/`-ContinueOnTestFailure` 不变）、更新双 APK 与清单 SHA-256 `2c5d1f963d2bb0fb2712cb71868be789d9acfd13767c0aab1f83bf714f759716`（仍 14 组 252 项，组上限之和 40 分钟）、README SHA-256 `9a128769d4efd28fb3731e5f6e2a50f307de59656069c6e137a7cb744d9f71ef`；ZIP SHA-256 `affb5adde18d398e87fccca153d9e1aa157fdb48349ee011875f17e17f851143`，按当次授权 Litterbox `time=1h` 仅上传 V8 ZIP 并回下载校验字节一致；链接与临时时间不落库。V1–V7.1 ZIP 保留未改。
- 验证边界：服务器无连接设备，V8 三个修复与文件诊断尚未在 Android 17 真机复测；需继续用 V8 包跑全量 252 项并回传 `summary.txt/json`、`failures.txt`、失败组日志及阻塞时 `files/test-diagnostics/asset-records-refresh.log`。未修改财务写入或数据库迁移；未提交或发布。

## 2026-12-22 V7 第三/四批、V8 真机验证与 V9 修复

### V7 其余批次与 V8 真机结果

- V7 第三轮 `runId=20261222-024204`（子集）：89 完成、88 通过、1 失败；`category-db` 19/20，唯一失败 `CategoryManualMergeTest.groupMergeUpdatesAllLedgersAndDisplaySnapshotsWithoutChangingFinancialFields` `:47` 手工 `INSERT INTO record_deletion_undo` 触发 `SQLiteConstraintException NOT NULL constraint failed: record_deletion_undo.sort_order 1299`；`record-db 28/28`、`session-recurring-db 28/28`、`ledger-db 10/10`；`backup-db` 3/32 通过，第 4 项 `BackupArchiveManagerTest.changedLocalAndBackupBalancesRequireAnExplicitChoice` 仅 `STATUS_CODE:1` 至整组 360.24s 超时，`preferences` 另跑。
- V7 `preferences` `runId=20261222-024952`：15/15 通过。四批去重合计：**184 完成、181 通过、3 失败、68 未完成**。
- V8 子集 `runId=20261222-025140`：**66 完成、61 通过、5 失败、0 错误、0 跳过、无超时**；`record-layout 12/12`、`asset-groups 21/21`、`main-layout 28/33`。V7 的两个超时（`AssetRecordsRefreshTest`、`AssetBalanceHistoryTest.mixedPaging...`）、滚动 `QuickRecordLayoutTest` 和分页 `multiPageBatchRestore...` 均已通过，确认 V8 的 `measureNaturalWidth` TextPaint 测量、游标 `CAST(... AS INTEGER)` 和 `canScrollVertically` 断言修复有效。
- V8 剩余 5 项失败（均在 `main-layout`）：
  - `StatisticsPeriodUiTest.customTabOpensPickerAndOnlyConfirmUpdatesOrKeepsPeriod`、`existingCustomRangeReopensAndCancelOrResetDraftsNeverApply`、`recreationKeepsAppliedCustomRangeAndDiscardsUnconfirmedDraft`：`openStatistics:263` 调 `.addToBackStack(null).commitNow()` 抛 `IllegalStateException: This transaction is already being added to the back stack at FragmentTransaction.disallowAddToBackStack ← BackStackRecord.commitNow`。`addToBackStack` 与 `commitNow` 互斥，属于测试 helper API 误用。
  - `RecordPresentationTest.quickEditor_keepsSeparateChoicesAcrossTransferRecreationAndSavesLeaf`、`quickEntry_invalidChoiceRequiresReselectionEvenAfterRecreation`：`checkCategoryChoices` `:504` 经 `:517` `pick(root, chosen)` 期望 `chosen=151` 实际 `original=148`（具体 ID 仅本次 fixture）。测试手动复用同一 ViewHolder，在点击前最后一次 `onBindViewHolder` 绑定的是 `original` 用于文字断言，随后直接 `performClick()`，Adapter 的监听器按该次绑定捕获类别，故实际选择原叶；点击匹配/重建绑定本身与动态 ID/叶子父级断言不需放宽。

### V9 最小修复（均为测试/诊断，无生产/财务/备份恢复代码改动）

- `StatisticsPeriodUiTest.kt:257-266`：保留 `.addToBackStack(null)` 导航语义，改为 `.commit()` 后显式 `fm.executePendingTransactions()` 同步完成事务；不改变页面/断言。
- `RecordPresentationTest.kt:479-486`：在验证复用 holder 显示 `original` 后，执行真实点击前重新绑定目标 `chosen` 行并断言文字，再 `performClick()`；保留所有动态类别 ID、叶子/父级路径、重建与保存断言，不写死 ID、不放松断言，生产 `CategorySelectorAdapter` 未改（其按当前绑定行捕获类别属于正常行为）。
- `CategoryManualMergeTest.kt:47-66`：按生产 `createRecordDeletionUndoValues` 的完整 NOT NULL 契约在手工 SQL 补充 `sort_order`（并显式提供 `ledger_id=1`、`fee=0`），增加合并后 `ledger_id/fee/sort_order` 保留断言；不放宽 `record_deletion_undo` 表约束，其他测试未发现同类缺失手工 `record_deletion_undo` INSERT。
- **备份诊断扩展与挂起边界**：`TestLifecycleDiagnosticsRule` 支持固定日志文件名；`BackupArchiveManagerTest` 使用 `backup-archive-manager.log`，`BackupRecordBalanceMergeTest` 使用 `backup-record-balance-merge.log`。Rule 仍在 `@Before` 前启动独立 daemon，按绝对阈值（10/20/30/60/90/120/180/240s，之后每 60s，不因阶段更新推迟）抓取 main、test/instrumentation 及相关线程脱敏栈持久化到 `files/test-diagnostics/`，512 KiB 上限、force-stop 后保留、`run-as` 可读、无 logcat 依赖。备份用例的 setup/resetInstallation（删库与清 `backup_internal`/`ledger_session`）、backup（encrypted exportTo）、restore（preview/commit）、conflict-import、preview-import、approval-import、verify 及 cleanup 均落盘固定阶段名。
- 备份挂起证据边界：V8 的 `AssetHistoryRepository` 游标修复不被备份导出/导入使用（`DataTransferManager` 全表读取，`BackupArchiveManager` 直接写表），备份第 4 项无资产流水分页；JUnit 默认 hash 顺序下前 3 项为不调用加密导出的 `v4Missing...`、`oldManifest...`、`legacyInteger...`，第 4 项 `changedLocal...` 是首个加密 `backup()/importFrom()` 用例。源码审计：读取循环均受 EOF/上限约束，DB helper/事务在 merge 周围关闭，偏好按已知文件 commit，无递归锁；首个加密流程包含 PBKDF2WithHmacSHA1 210000 次迭代与 `CipherInputStream`/`ZipInputStream` 路径，服务器无设备与 Android 17 运行环境无法确认具体阻塞点，`V9` 文件诊断将在下一次真机运行给出精确阶段和栈。**未修改任何备份/恢复生产代码；若栈证据指向生产缺陷，需报告后安排独立复核。**
- V9 串行构建：`./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`（UP-TO-DATE，15s）；`:app:assembleVerificationDebugAndroidTest --console=plain`（BUILD SUCCESSFUL，42s）。App APK 与 V8 字节相同（生产代码未改），SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`；新 Test APK 1028092 字节，SHA-256 `05b1318c9843efdd21aed205965cb76b70670374c748d7da85479f8f7ac3fa9a`；证书仍一致，`android:debuggable=true`，runner/target 不变。
- V9 离线包复用 V7.1 修正 PS5.1 脚本（SHA-256 `eca1fee207180423e8f0f5bc4be7c2388be0d4d21c3e4384bed037ecf040f639`）、更新双 APK/清单 `215418c6454f002de05070af3e7cd4103e11fdada9ebb824acfff8d1e5eda343`（14 组 252 项，超时预算同 V7.1）与 README `8dbf22eee73fc5fece88e2b7139494a68033cc1f048732908be1665973467f50`；ZIP SHA-256 `4cf678a0fb88e5530f99fb1a945fc162f751eb271a4918fcc091a223eb4fe538`，按当次授权 Litterbox `time=1h` 仅上传 V9 ZIP 并回下载校验字节一致；链接与临时时间不落库。V1–V8 ZIP 保留未改。
- 验证边界：服务器无连接设备，V9 测试修复与备份文件诊断尚未在 Android 17 真机复测；需运行 V9 全量 252 项并回传 summary/failures/日志；若 `backup-db` 再次阻塞，回传 `files/test-diagnostics/backup-archive-manager.log`。未修改财务写入、迁移或备份恢复生产逻辑，未提交或发布。

## 2026-12-22 V9 真机结果与 V10 备份诊断加固

### V9 最终真机结果（Android 17，`runId=20261222-030237`）

- 前 12 组共 205 项全部通过；`backup-db` 前 3 项通过，第 4 项 `BackupArchiveManagerTest#changedLocalAndBackupBalancesRequireAnExplicitChoice` 挂起至整组 `360.21s` 上限；未进入 `BackupRecordBalanceMergeTest`。最终计数：**12/14 组完整通过，seen=208/252，passed=208，failed=0，errors=0，skipped=0**（12 完整组 205 项 + `backup-db` 已完成 3 项）。
- V9 `preferences` 另轮 `runId=20261222-031232`：**15/15 通过（2.22s），`SUBSET_PASS`**，已真实完成，非沿用 V7 证据。与 `20261222-030237` 做同版不重叠合并：**223 完成、223 通过、0 失败、0 错误、0 跳过、29 未完成**（252-223；未完成均为 `backup-db` 剩余项）。
- 已确认 V9 修复有效：`main-layout`、`category-db` 等 12 组全部通过，说明 `StatisticsPeriodUiTest` 3 项、`RecordPresentationTest` 2 项和 `CategoryManualMergeTest` 手工撤销行补齐均通过真机验证；V8 的生产布局/游标/滚动修复继续有效。
- V9 `backup-db` 第 4 项仍复现。`run-as` 读取的 `files/test-diagnostics/backup-archive-manager.log` 在组启动后 12/24/36/48s 及最终均为 **680 字节**：仅含头与 12 条 `STAGE`，最后为 `helper:backup:start`（91ms），没有任何 `SNAPSHOT` 或线程栈行；测试进程已 force-stop，文件保留。

### V9 诊断为何没有栈（证据与推断边界）

- 证据（源码/V9 测试 APK 字节码与文件内容）：
  1. V9 watchdog 只睡眠 250ms 后按绝对阈值（10/20/30/60/90/120/180/240s，之后每 60s）尝试写快照；它**没有** `WORKER_STARTED`/周期 `HEARTBEAT`，无法区分工作线程未调度、被阻塞还是被挂起。
  2. V9 的阈值和阶段计时使用 `SystemClock.uptimeMillis()`；该时钟在设备深睡时暂停，因此外部墙钟 12/24/36/48s 的检查可能早于其达到 10s 阈值。文件里的 stage 耗时也只有 0–91ms，无法证明 uptime 时钟在挂起期间继续前进。
  3. V9 的 `Session.stage` 与 watchdog 快照写入共用同一个 `Session.lock` monitor，且 `watch()` 在持有该 monitor 时调用 `appendStacksLocked()`/`Thread.getAllStackTraces()`；若任一方向在文件写入或全线程栈抓取中阻塞，另一方也会被阻塞。
  4. V9 `appendLocked` 用 `runCatching { ... }` 吞掉所有文件写入异常，文件内没有异常类别；watchdog 抓栈也没有开始/超时/失败分段。V9 快照头尚未出现，说明 worker 未进入或未完成阈值分支（或尚未取得 monitor），但仅凭 680 字节文件无法唯一确定是 uptime 时钟、worker 调度/异常还是锁/写入阻塞。
- 结论：现有 V9 证据不足以唯一判定挂起根因；**诊断自身存在可确认的可观测性缺陷**（无心跳、uptime 计时、锁覆盖抓栈/写入、静默吞异常、无抓栈超时/错误行）。V10 直接修复这些诊断缺陷，不猜测生产备份代码。

### 实际 `exportTo`/测试路径审计（V10 诊断覆盖依据）

- `BackupArchiveManagerTest` 挂起用例在 `helper:backup:start` 后实际依次经过：构造 `BackupArchiveManager(context)`（仅字段赋值）→ `ByteArrayOutputStream` → `exportTo(output,password)`。
- `exportTo` 实际边界：密码长度检查 → `SecureRandom` 生成 16B salt/16B nonce → `output.write(36B CTB3 header)` → `PBKDF2WithHmacSHA1`（210000 次，512-bit）→ `AES/CTR` `Cipher.init` → `HmacSHA256` `Mac.init` + header update → 密钥清零 → `exportZipTo(CipherOutputStream(MacOutputStream(output, mac), cipher))`。
- `exportZipTo` 实际边界：`DataTransferManager.exportTables` 只读事务全表读取（该用例仅 1 个资产、无流水/照片）→ 分类 ledger 归一化 → `sourceId()` 读取/首次 commit `backup_internal.source_id` → JSON manifest（aliases/`typedPreferences`）→ 引用照片 URI 集合 → `WallpaperHelper.backupFiles/currentImageId` → manifest 大小检查 → `ZipOutputStream` 写 manifest/photos/wallpapers → `seedSelfMappings` 写事务 → Zip/Cipher/Mac 关闭及 MAC 写出。
- 源码核对：读取/写入循环均受 EOF 或大小上限约束；`DataTransferManager` 的 `use` 与 `seedSelfMappings` 的事务在 finally 关闭；偏好按已知文件读取、`sourceId` commit；该路径未发现递归 Java 锁或无限循环。服务器无连接 Android 17 设备，无法确认实际阻塞帧；**V10 未修改任何备份/恢复生产代码、加密算法、备份格式、数据库/迁移、UI 或既有断言**。

### V10 精准诊断（仅 verification androidTest，私有固定日志）

- `TestLifecycleDiagnostics.kt`（V10）：
  - 仍以 JUnit `@Rule` 包裹完整 `@Before`→test→`@After`，在 `@Before` 前启动 daemon worker；日志仍在隔离 verification app `files/test-diagnostics/`，force-stop 后保留、`run-as` 可读、不依赖 logcat、不使用 `sendStatus`。
  - 文件头升为 `CARDTALLY_TEST_DIAGNOSTICS v3`。`stage()` 由测试线程同步直接 append，不再持有 watchdog 的 monitor；worker 启动后立即写 `WORKER_STARTED`，随后立刻及每 1s 写 `HEARTBEAT`（含 `elapsedMs`、`uptimeMs`、当前 `stage`、`workerAlive`），阈值使用 **`SystemClock.elapsedRealtime()`**（深睡也前进），绝对阈值改为 **2/5/10/20/30/45/60/90/120/180/240s，之后每 60s**，阶段更新不推迟。
  - 每次快照先写 `SNAPSHOT`/`SNAPSHOT_BEGIN`，再逐个抓取 main、test/test-instrumentation 及最多 3 个名字含 instr/instrument 的线程；每个线程由独立 daemon helper 抓栈并用 1000ms latch 有界等待，抓栈在文件锁之外完成；写 `STACK_CAPTURE_BEGIN role/state`、成功 `THREAD role/state/frames`（最多 60 帧 class.method(file:line)）或 `STACK_TIMEOUT role/timeoutMs`/`STACK_ERROR role/class`。worker/写入异常显式记 `WORKER_ERROR class=...`/`WRITE_ERROR where=... class=...`；停止记 `STOP`/`WORKER_EXIT`/`WORKER_STOP_TIMEOUT`。普通 append 使用 250ms 有界 `tryLock`，抓栈不持锁；512KiB 上限裁剪、脱敏范围（仅测试名、固定阶段、耗时、线程角色/状态、类/方法/文件/行号栈帧）不变。
- `StageDiagnosticStreams.kt`（新增，androidTest）与测试 helper：
  - `StageDiagnosticOutputStream` 在真实委托流边界记录固定阶段：首次 header 写 enter/return/error、随后首次 cipher 写 enter/return/error、single-byte、flush enter/return/error、close enter/return/error；不改写任何字节。
  - `StageDiagnosticInputStream` 记录 first-read enter/return/error、eof、close enter/return/error。
  - `BackupArchiveManagerTest` 的 `backup()` 标记 `helper:backup:start`、`manager-created`、`buffer-created`、`stream-created`、`call-export-to`、`export-to-returned`、`bytes-copied`、`done`；`importArchive()` 标记 manager/stream 创建、`call-start`、`call-done`、`done`；原用例的 asset/backup/reset/restore/update/conflict/preview/approval/verify 阶段全部保留。`BackupRecordBalanceMergeTest` 同步接入同级 stream 边界与 helper 阶段。
  - 隐私：不写界面文本、fixture 值、账号/分类名、金额、密码、异常消息或设备标识；日志仅存在于 verification 测试进程私有 files，不引入任何生产日志。

### V10 串行构建与离线包

- V10 改动仅限 androidTest 诊断/stream wrapper 和文档；生产 App APK 与 V8/V9 字节相同。
- 串行构建：`./gradlew --no-daemon --no-parallel :app:assembleVerificationDebug --console=plain`（`BUILD SUCCESSFUL`，18s，全部 UP-TO-DATE）；随后 `:app:assembleVerificationDebugAndroidTest --console=plain`（`BUILD SUCCESSFUL`，36s，4 executed）。
- App APK：24372444 字节，SHA-256 `285ef27b4bb41810f42baf0befd547e0e9ed427c90c0f9b17a0039bfdefe9cb0`；Test APK：1028092 字节，SHA-256 `34525ce6f993af716b4d3868c55494b00dc9193537e816a3169790ae85f0c9e5`。两 APK 证书 SHA-256 仍为 `558b2bf4fa716a7ac362c9cb34bd2b0cc87d08176fb50c6a70508bd48617c01e`；verification app `android:debuggable=true`，runner/target/versionCode 不变。
- 离线包复用 V7.1 修正 PS5.1 脚本（SHA-256 `eca1fee207180423e8f0f5bc4be7c2388be0d4d21c3e4384bed037ecf040f639`，`$suiteGroups`/`-Groups`/`-ContinueOnTestFailure`/超时预算不变）、更新双 APK/清单/README：清单 SHA-256 `10cc51cd8bf422aeb6540c0bc7c35ebff3f8d6e806e883a95d230614da69efb3`（14 组 252 项，上限和 40 分钟）、README SHA-256 `918bd8360eb10e282ca77b122c5a456640829cb98a72f78d1caf1432a99b0ab7`。
- V10 ZIP `cardtally-device-20261222-v10.zip`：21958854 字节，SHA-256 `66c3528cd4f64606decf22b0dd0237a05a123674c815f330e4eaa73f15da3005`；已按当次授权仅上传 V10 ZIP 到 Litterbox `time=1h`，回下载校验 HTTP 200、字节一致、ZIP 完整、双 APK 与清单哈希匹配；链接与临时过期时间不落库。V1–V9 既有 ZIP 保留未改（V9 ZIP SHA-256 仍 `4cf678a0fb88e5530f99fb1a945fc162f751eb271a4918fcc091a223eb4fe538`）。
- 复测方案：先在真机手动安装 V10 双 verification APK，单跑 `BackupArchiveManagerTest#changedLocalAndBackupBalancesRequireAnExplicitChoice`，约 5–15s 时或 force-stop 后用 `adb exec-out run-as com.example.cardtally.verification cat files/test-diagnostics/backup-archive-manager.log` 回传日志；该文件应含立即 `WORKER_STARTED`/每秒 `HEARTBEAT`、精确最后 `STAGE`/stream 边界和 2s/5s/10s... `SNAPSHOT` 线程栈。若单测通过，再运行 PS5.1 脚本全量 14 组 252 项（可单独补跑 `preferences`），回传 `summary.txt/json`、`failures.txt`、失败组日志和备份日志；若栈指向生产备份/恢复缺陷，先报告根因与拟改范围并安排独立复核，不直接改生产备份/财务逻辑。
- 边界：服务器无连接设备，V10 尚未在 Android 17 真机复测；本轮仅按要求串行构建 verification 双 APK，未运行 JVM/设备测试，未修改备份/恢复生产代码，未提交或发布。

## 2026-12-22 V10 真机两轮事实与 V11 隔离前台宿主差分

### V10 单例 Android 17 两轮设备事实（仅记录观测，不推断具体厂商冻结原因）

- **第 1 轮 V10 单例**：外部在 `60.22s` 中止；`files/test-diagnostics/backup-archive-manager.log` 在 5/15/30/45/60s 读取均为相同 `7670` 字节。日志可见 `export:stream-header-write-return` 于 `130ms`，`HEARTBEAT` 于 `1007/2010/3032ms`，此后无新内容；唯一快照在 `2010ms`，主线程空闲，测试线程栈为 RUNNABLE：`Conscrypt EVP_DigestUpdate` → `BouncyCastle HMac.doFinal` → `PKCS5S2ParametersGenerator.F` → `PBEPBKDF2.engineGenerateSecret` → `SecretKeyFactory.generateSecret` → `BackupArchiveManager.backupKeys:486` → `exportTo:66` → `BackupArchiveManagerTest.backup:487` → 用例 `:242`。该 2010ms 栈是旧快照，不能证明后续时刻仍运行。
- **第 2 轮 V10 单例**：首次导出 header `145ms`，首次 cipher 写入 `3893ms`，首次导出完成 `3906ms`，add-record 完成 `3913ms`，第二次导出 header 完成 `3915ms`；随后至 `30.9s` 诊断文件不变，最后 `HEARTBEAT` 为 `3049ms`，5/20/30s 读取均为 `9053` 字节。`top` 显示 instrumentation CPU 92.3%、3.65s 后降至 0.0%，累计 `TIME+3.90`；20s 时进程 24 个线程全为 `S`、CPU 0。`dumpsys active instrumentation` 显示 `procstate=4`、`cached=false`、`isPendingFreeze=false`、`isFrozen=false`。该轮证明首次 PBKDF2/完整导出约 3.8–3.9s 可正常完成，随后在约 3.9s 时间窗出现全进程不推进；不把原因断定为具体厂商冻结、ART、锁或测试超时，等待 V11 差分与本地实时状态区分。
- **V10 诊断解读**：`3049ms` 后下一次心跳应在约 `4049ms`，进程在约 `3915ms` 后停止推进，故“最后心跳 3049ms”不是 worker 单独在 3s 退出；V10 默认心跳/栈机制保留到 V11。生产算法/参数/格式未改。

### V11 最小差分实现（仅 verificationDebug / androidTest）

- **仅 verificationDebug 源集的空白原生宿主**：
  - 新增 `app/src/verificationDebug/java/com/example/cardtally/testing/VerificationHostActivity.kt`：继承 `android.app.Activity`，无数据库、SharedPreferences、调度、Analytics、AI 或业务逻辑；`onCreate` 仅添加 `FLAG_KEEP_SCREEN_ON` 并设置空 `View`。
  - 新增 `app/src/verificationDebug/AndroidManifest.xml` 声明 `com.example.cardtally.testing.VerificationHostActivity`，`exported=false`、`excludeFromRecents=true`、`theme=@android:style/Theme.Material.Light.NoActionBar`。AGP `:app:sourceSets` 核实该源集路径为 `app/src/verificationDebug/java` / `app/src/verificationDebug/AndroidManifest.xml`；合并后的 `verificationDebug` manifest 含该 activity，dev 合并 manifest 不含，dev 类输出不含 `VerificationHostActivity`。`android:debuggable=true` 保持。
- **仅 backup-db 两个测试类用规则包裹**：
  - 新增 `app/src/androidTest/java/com/example/cardtally/testing/ForegroundHostRule.kt`，用显式组件名字符串 `com.example.cardtally.testing.VerificationHostActivity` 和 `Intent` 启动，不直接引用 verification 特有类；`BackupArchiveManagerTest` 与 `BackupRecordBalanceMergeTest` 改为 `RuleChain.outerRule(diagnosticsRule).around(foregroundHostRule)`（诊断在外层先启动，宿主内层包裹 `@Before`/业务/`@After`）。dev 构建走 `host:skipped-not-isolated`，不启动宿主。
  - 宿主默认启用；`InstrumentationRegistry` 参数 `cardtallyForegroundHost=false`（或 `0`）关闭作对照。日志固定记录 `host:start`、`host:resumed`、`host:close`（禁用记 `host:disabled`；非隔离构建记 `host:skipped-not-isolated`；关闭失败记 `host:close-error`）。
  - 保留原 `@Before`/`@After` reset、所有业务调用、加密/参数/格式与断言不变。
- **第二级线程栈对照**：`TestLifecycleDiagnosticsRule` 默认保持 V10 心跳与栈不变；新增 instrumentation 参数 `cardtallyStackSamples=false`（或 `0`）仅关闭线程栈快照，保留 stage 与每秒 heartbeat，并在文件内标记 `STACK_SAMPLING_DISABLED`。参数缺省/true 时行为不变。
- **backup-db 预算**：源码审计 32 项中 `BackupArchiveManagerTest` 15 项含约 31 次 PBKDF2 派生（swapped 5、freshRestore 5、wrongPassword 2、changedLocal 7、balanceEvents 12），`BackupRecordBalanceMergeTest` 17 项走未加密 ZIP 无 PBKDF2；按实测完整加密导出约 3.8s 估算主要加密工作约 120–150s。`scripts/verification-device-groups.ps1` 与离线清单把 `backup-db` 组上限由 360s 收紧为 **240s**（32 项，卡住仍可停止并保留诊断），总超时仍保持 **40 分钟**（组上限之和 38 分钟，余 2 分钟余量）；14 组 252 项与类列表不变。
- **脚本/清单核实**：V7.1 修正 PS5.1 脚本未改（SHA-256 `eca1fee207180423e8f0f5bc4be7c2388be0d4d21c3e4384bed037ecf040f639`，`$suiteGroups`/`-Groups`/`-ContinueOnTestFailure`/finally 保留）；离线清单 14 组 252 项、`backup-db` 220->240s、总超时 40 分钟；两个 backup-db 类合计 15+17=32 项，清单全部 14 组类覆盖/总数已核对。

### V11 串行构建与离线包

- 串行构建：`:app:compileDevDebugAndroidTestKotlin` `BUILD SUCCESSFUL`（53s，证明 dev androidTest 不依赖 verification 特有类）；`:app:assembleVerificationDebug` 最终 `--rerun-tasks` `BUILD SUCCESSFUL`（2m20s，34 tasks executed）；`:app:assembleVerificationDebugAndroidTest` `BUILD SUCCESSFUL`（最终 23s；首次编译 40s）。所有 Gradle 任务串行。
- App APK（verificationDebug，`com.example.cardtally.verification` 0.0.5/5，`android:debuggable=true`）：24,170,488 字节，SHA-256 `9dcc945e175599713b840576e8da78b6672b3f7d431428021bacb71d06ee9f3a`；Test APK：1,028,092 字节，SHA-256 `83395ba3256251cda68a72400cd084cc5c2ed997ae138fc376b8ea45447fef7e`。两 APK 证书 SHA-256 仍为 `558b2bf4fa716a7ac362c9cb34bd2b0cc87d08176fb50c6a70508bd48617c01e`；runner/target 不变。测试 APK dex 含 `cardtallyForegroundHost`、`cardtallyStackSamples`、`host:start/resumed/close/disabled`、`STACK_SAMPLING_DISABLED` 与显式组件字符串。
- 离线包 `cardtally-device-20261222-v11.zip`：21,955,374 字节，SHA-256 `93021a09839d08b370adca1a91cacf6c18f03bda74c9c3b87f90ede226467442`；复用原 PS5.1 脚本、清单 SHA-256 `899b099dfe8339f92dfdb908c6c202ef211033b3d8ab79478371a689642e7f2c`、README SHA-256 `b7788b54ecd70ea9f3d12ee17a008b03aa60a59ad7d883875f94b7ebe220a7a3`；V1–V10 ZIP 保留未改（V10 ZIP SHA-256 仍 `66c3528cd4f64606decf22b0dd0237a05a123674c815f330e4eaa73f15da3005`）。已按当次授权仅上传 V11 ZIP 到 Litterbox `time=1h`，回下载校验 HTTP 200、字节一致、ZIP 完整、双 APK/脚本/清单哈希匹配；链接与临时过期时间不落库。
- 复测命令：默认全量 PS5.1 脚本（host + stack 默认开）；手动安装双 APK 后单例默认、`-e cardtallyForegroundHost false` 对照、`-e cardtallyStackSamples false` 第二级对照、两者都关对照；手动 `am instrument -e class BackupArchiveManagerTest,BackupRecordBalanceMergeTest -e cardtallyForegroundHost false` 整组对照。日志通过 `adb exec-out run-as com.example.cardtally.verification cat files/test-diagnostics/backup-archive-manager.log` / `backup-record-balance-merge.log` 读取，观察 `host:*` 与 `HEARTBEAT`/`SNAPSHOT`/`STACK_SAMPLING_DISABLED`。
- 边界：服务器无连接设备，V11 尚未 Android 17 真机复测；本轮仅按要求构建/打包/上传，未运行 JVM/设备测试，未改生产业务、生产加密/格式或设备策略，未提交/发布/委派；若 V11 证据指向生产备份/恢复缺陷仍先报告并安排独立复核。

## 2026-12-22 V11 backup-db 子集通过、日常构建与 JVM 实测

### 本地 V11 真机子集（`runId=20261222-035338`）

- 本地 Android 17 真机运行 V11 `backup-db`：**32/32 项通过，`SUBSET_PASS`，耗时 146.66s**；使用已下载的同版 V11 离线包。另轮全量 14 组 252 项正在本地运行，本轮未收到其最终结果，不预记全量通过。
- **不拼接 V9 全过**：V9 的 `20261222-030237` + `preferences 20261222-031232` 为 V9 同版不重叠 223/252（29 项未完成），与 V11 不是同一构建/测试包，不能拼成 252 全过。V11 是否全过必须以 V11 自己的全量结果为准。
- 前台条件通过仅记录为差分事实：不据此推定具体厂商冻结原因；V10 记录的两轮观测边界仍保留，生产加密/格式/业务逻辑未因该子集通过而修改。
- 预算核查：`scripts/verification-device-groups.ps1` 与离线清单当前 `backup-db` 组上限为 **240s**，实测 `146.66s`，余量约 `93.34s`（约为实测的 1.64 倍）；预算足够，无需调整，卡住仍可在 240s 有界停止并保留诊断。

### 服务器日常 Debug 构建与 JVM 实测（当前工作树）

- 按仓库入口串行运行 `./gradlew --no-daemon --no-parallel :app:assembleEverydayDebug --console=plain`：`BUILD SUCCESSFUL`（21s；35 tasks，4 executed，31 up-to-date）。产物 `app/build/outputs/apk/dev/debug/app-debug.apk` 已由 `assembleDevDebug` 镜像到 `app/build/outputs/apk/debug/app-debug.apk`，两文件 `cmp` 完全一致：28,736,500 字节，SHA-256 `60d56d35a27a80400393b4648cc9d5a6f90b053e57547906ed2adb4bcaa0b59b`；包名 `com.example.cardtally`、versionCode `5`/versionName `0.0.5`、minSdk 24/targetSdk 34、`android:debuggable=true`、签名证书 SHA-256 `06ab7f04be1462c67e4b0ab281b43e18beff08f8ad8f5f49e549cf3b31c39187`（CN=CardTally）。
- 随后串行运行 `./gradlew --no-daemon --no-parallel :app:testEverydayUnitTest --rerun-tasks --console=plain`（为取得最新执行 XML 强制重跑）：`BUILD SUCCESSFUL`（1m58s；24 actionable tasks，24 executed）。重新生成的 `app/build/test-results/testDevDebugUnitTest/TEST-*.xml` 共 **59 个 XML / 291 项测试，failures=0、errors=0、skipped=0**；全部 XML mtime 为 `2026-12-22 03:59:53`（最新执行结果），未发现失败/错误/跳过用例。
- 保留现状：未安装 APK、未提交/发布/委派、未修改生产逻辑；临时 V11 离线包与 APK 未被覆盖，V11 ZIP 仍为 21,955,374 字节/SHA-256 `93021a09839d08b370adca1a91cacf6c18f03bda74c9c3b87f90ede226467442`，verification APK 仍为 `9dcc945e...` / `83395ba3...`。
- 验证边界：服务器无连接设备，仅完成当前日常 Debug 构建与 JVM 291 项实测、核对本地回传的 V11 backup-db 子集；V11 全量 14 组 252 项仍待本地回传结果后再补记，不能以 JVM/子集或 V9 结果替代 V11 全量。

## 2026-12-22 V11 全量最终验收结果（Android 17 隔离验证）

- 本地 V11 全量运行 `runId=20261222-035746`：`scope=full`、`fullVerification=true`，结果 **`PASS`、`exitCode=0`**；北京时间 `2026-12-22 04:03:31` 结束，耗时约 `5m45s`。**14/14 组、252/252 项全部通过，failed=0、errors=0、skipped=0、notRun=0**；`failures.txt` 为 `No failures.`。本地结果文件位于 `results/20261222-035746/`（`summary.txt/json`、`failures.txt` 及各分组日志）。
- 运行绑定哈希与交付 V11 包一致：`appSha256=9dcc945e175599713b840576e8da78b6672b3f7d431428021bacb71d06ee9f3a`，`testSha256=83395ba3256251cda68a72400cd084cc5c2ed997ae138fc376b8ea45447fef7e`。
- 逐组结果与耗时：`agent 19/19 (18.09s)`、`amount-render 10/10 (6.84s)`、`ledger-form 8/8 (12.97s)`、`main-layout 33/33 (63.83s)`、`record-layout 12/12 (6.08s)`、`record-sheets 5/5 (10.08s)`、`screen-state 11/11 (2.02s)`、`asset-groups 21/21 (3.19s)`、`category-db 20/20 (6.61s)`、`record-db 28/28 (12.48s)`、`session-recurring-db 28/28 (4.22s)`、`ledger-db 10/10 (4.15s)`、`backup-db 32/32 (147.32s)`、`preferences 15/15 (1.84s)`。
- 前一次 `runId=20261222-035704` 仅因 ADB 重复传输导致安装中断，无用例执行/计数，与成功运行 `20261222-035746` 分开记录，不计入通过或失败。此前 V11 `backup-db` 子集 `20261222-035338` 仍作为单独的 32/32 子集证据保留，不与 V9 拼接；本轮全量已独立覆盖 14 组 252 项。
- **最新验收结论**：当前工作树日常 Debug 构建通过（28,736,500 字节，SHA-256 `60d56d35a27a80400393b4648cc9d5a6f90b053e57547906ed2adb4bcaa0b59b`，包 `com.example.cardtally` 0.0.5/5）、日常 JVM 单测 59 XML/291 项全部通过（0 失败/0 错误/0 跳过）、Android 17 隔离验证 V11 全量 14 组/252 项全部通过（`PASS`/exitCode0）；历史失败记录全部保留，不覆盖旧结论。
- **验证边界**：`backup-db` 通过时使用 verificationDebug 的空白前台测试宿主，仅说明该前台测试条件下本轮通过；不代表后台运行已得到同等验证，也不构成对具体厂商冻结原因的确认。生产业务、生产加密参数/算法/格式、设备策略均未因此修改；本轮为测试验收，未正式发布、未提交代码、未上传新包；记录不包含设备信息、标识或地址。
