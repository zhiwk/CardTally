# Task Entrypoints

## 所有任务都先读

1. `README.md`
2. `AGENTS.md`
3. `docs/collaboration/README.md`

## 涉及业务规则 / 数据逻辑时再读

1. `docs/requirements/decisions/business_rules.md`
2. `app/src/main/java/com/example/cardtally/database/DatabaseHelper.kt`
3. 受影响页面对应的 Fragment / Adapter / Model

## 涉及页面重构 / 信息架构 / 首版产品方向时再读

1. `docs/requirements/plans/2026-03-26-cardtally-implementation-plan.md`
2. `docs/requirements/plans/2026-03-26-cardtally-product-restart-design.md`
3. `docs/requirements/plans/*.md`

## 涉及视觉设计 / UI 风格时再读

1. `DESIGN.md`
2. 当前页面对应的布局、Fragment、Adapter 和资源文件

## 涉及历史计划 / 过程文档时再读

- `docs/requirements/plans/*.md`
这些文件可用于理解历史执行意图或阶段性方案，但不能直接当成当前代码现状的权威来源，必须回到代码与高可信文档验证。

## 常见任务入口

### 改默认分类目录

先读 `database/DefaultCategoryCatalog.kt`、`ReferencedCategoryCatalog.kt`、`MergedCategoryMigration.kt`、`CategoryDefaultsSeeder.kt`、`CategoryDefaultsAppender.kt`、`DatabaseHelper` 的升级/打开/全空补建入口，以及 `BackupArchiveManager.removePristineSeed`。当前按2026-10-23融合分类决策使用15支出父类/91二级、9收入父类/29二级，共144节点；三餐统一餐饮。onOpen→completeOnce按目录版本2在事务内先整理明确旧路径再补齐并标记完成，覆盖已为v43和已完成版本1的旧库。旧19节点与参考177节点的路径见迁移器；未知自定义/深层子树/无法细分名称保留，不猜测、不清库。同名根叶子不转父类；合并叶子时同步records/recurring_records/record_deletion_undo分类ID及backup_import_map，不改金额及历史名称快照。持久化别名保证提交后标准/快速排序偏好可幂等恢复。分类、目录状态、别名均为数据库本地；后两者不参与财务备份，成功后不随每次打开恢复删除/重命名项。备份严格空白种子识别兼容19/177/144目录。新账本仍共享全局分类，不复制分类。


### 改底部菜单样式选择

先读 BottomNavigationSettingsFragment、BottomNavigationPreferences、BottomNavigationShellRenderer、view_bottom_navigation_shell、ElasticBottomNavigationView、AiNavigationButton 与 MainActivity.refreshBottomNavigationStyle。默认悬浮；悬浮胶囊最小 60dp 高、外侧至少 16dp、底部 8dp、1dp 描边和 3dp 阴影，宽度按可见项收敛（理想值 80dp×可见项+8dp，受可用宽约束）并整组居中；5 项在可用宽内均分。主胶囊与独立 AI 圆形共用 BottomNavigationShellRenderer.resolveRowHeight 的同一外高：最大(60dp、dock 内容高度+上下 padding、AI 圆形固有边长)，dock 与圆形被设置相同明确高度；注意 Material makeMinHeightSpec 会把 padding 加到 getSuggestedMinimumHeight 上，Elastic 的兜底 minimumHeight 必须减去 padding，禁止把圆形放大去迁就旧 dock 高度。标准字体外高 60dp，大字号整体同步增长不裁字，悬浮左右/吸附/预览均走同一规则，无 AI 时由 dock 内容高度决定。选中胶囊自绘宽 min(72dp, itemWidth-8dp)、高 viewHeight-paddingTop-paddingBottom，四边约 4dp 实距；图标/标签视觉栈居中时排除 labelGroup padding，保持 12sp 字号。吸附为 nav_shell 单层全宽实底卡片（顶部 12dp 圆角、底部直角、无描边/阴影、上下 shell padding 2dp，标准总高约 64dp），内部 ElasticBottomNavigationView 透明且无 elevation，页面 bottomToTop=nav_shell，不再追加悬浮避让。

图标改为导航专属 24dp viewBox、圆角 2dp 描边的线性资源 ic_nav_ledger/ic_nav_statistics/ic_nav_assets/ic_nav_agent/ic_nav_profile（机器人轮廓适当放大统一视觉重量），勿复用到其他页面，也不要在矢量内写 tint；选中胶囊/圆形统一使用 navigation_selected_light（浅 #E9EBEE / 深 #353C45），选中文字 medium、未选中 normal 且维持 onSurfaceVariant 对比；仅一个入口选中。底栏描边使用专属 navigation_outline_light（浅 #D5D8DC / 深 #4A525C，深色略暗），仅 navigation_dock_outline 引用，勿改全局 outline_light。按钮图标 22dp、标签 12sp、图标与标签间距 2dp 并居中；大字号下胶囊和独立圆形均按内容增长，窄屏保留至少 48dp 触控槽。悬浮轻度按压（胶囊/图标约 6%，独立圆形 1.04 缩放）与弹性滑动保留，系统动画缩放为 0 时吸附无动画。保持系统栏对比、壁纸下背景强制不透明及现有无障碍检查契约。

「AI 入口样式」独立于菜单位置：新安装无保存值默认 IN_MENU；旧版本升级且未保存 ai_entry_style 时保留原 SEPARATE_CIRCLE 默认并写入显式偏好，已保存值不覆盖。迁移在首次 getAiEntryStyle 时依据 bottom_navigation_prefs 是否已有导航键及 PackageManager lastUpdateTime - firstInstallTime > 60 秒判定（容忍新安装时间戳抖动），并在独立 navigation_compat_prefs 记录 ai_entry_style_resolved（不进入备份）；旧用户缺值按 circle，新安装按 menu，未知/非字符串按同一迁移。显式保存以 bottom_navigation_prefs/ai_entry_style 参与既有备份和字符串类型校验，不自动打开 AI 总开关。独立圆形最小 60dp 高、与主栏间距 8dp，左右镜像：悬浮靠 16dp 外距+整组居中；吸附外侧 8dp、上下 2dp、内侧 8dp，无独立阴影/描边、未选中透明，融入单层卡片。AI 助手为独立沉浸页：从菜单内或独立圆形进入时立即隐藏整个 nav_shell，不显示 AI 项/圆形选中态，不留给底栏的高亮；返回真实来源页后恢复该页选中。相关测试源码为 AiEntryStyleTest（含兼容默认纯函数）、AiEntryPositionTest 与 AiNavigationStyleTest，设备测试仅允许隔离 verification 变体。

「AI 入口位置」仅在独立圆形样式显示：AiEntryPosition 缺失/未知默认 LEFT，RIGHT 可选；以 string ai_entry_position 独立存入 bottom_navigation_prefs，参与既有备份和类型校验，不覆盖样式或总开关。MainActivity/渲染器调整原圆形 View 在 nav_shell 中的顺序及左右 margin，其他菜单内部顺序不变；切回菜单内隐藏位置单选组但保留选择，关闭 AI 也不清除。修改时同时核对两种菜单位置、左右切换、二级页隐藏、重建与勾选态。

同页「菜单排序」先读 BottomNavigationOrder/BottomNavigationDestination、BottomNavigationOrderAdapter 和渲染器 rebuildMenu/applySelection。getVisibleMenuOrder 只列当前可见菜单内入口；手柄 ItemTouchHelper 拖拽中的 move 通过 onOrderPreview 即时刷新预览，结束或读屏上移/下移后以 mergeVisible 合并并保存，保持隐藏/独立 AI 的完整排序槽位。item_order 为稳定英文 key 的逗号分隔 string，同存 bottom_navigation_prefs 并纳入备份类型校验；未知/重复项丢弃，缺项按默认补齐，不用资源整数 ID 或本地化标题保存。恢复默认仅清除此键。菜单用原菜单 ID/新导航图标/文案重建并直接恢复勾选，不能通过 selectedItemId 触发跳页；同时核对预览中的独立 AI 选中、页面重建、原冷启动页和弹性指示器按可见 ID 顺序重新定位；真实 AI 沉浸页隐藏整个底栏，不保留 AI 勾选态。NavigationBarMenu 对所有菜单项调用 setExclusiveCheckable(true)，MenuItemImpl.setChecked(false) 仍会执行 setExclusiveItemChecked(this) 并把该项选中，因此 applySelection 只能对目标项写一次 isChecked=true（由 MenuBuilder 统一清除同组其他项），绝不能循环写 false；rebuildMenu 重建后只恢复期望的 selectedId。回归覆盖“非最后项账单”“独立 AI+重排/预览+边界”并保持当前设备清单 325 项（14 组，agent 82 项、record-db 32 项、main-layout 35 项）。排序列表随样式选择更新，生命周期退出保存已移动内容并释放 helper/adapter。相关 JVM 为 BottomNavigationOrderTest，设备场景扩展到既有 AiNavigationStyleTest，默认不运行。

底部菜单样式页顶部固定实时预览：复用 view_bottom_navigation_shell 布局和 BottomNavigationShellRenderer，与真实底栏同一测量/选中/样式逻辑，但把预览根/胶囊/圆形 ID 改成 navigation_preview_*，避免和 Activity 的 nav_shell/bottom_navigation/ai_navigation_button 冲突。预览位于滚动区外且不套卡片，反映样式、AI 样式/左右、实时拖动排序、恢复默认及当前资产/AI 显隐；点击只切换预览高亮，不跳转、不写偏好、不破坏当前页，平台重建由 outState 保留预览高亮。AI 总开关关闭时不显示圆形/AI 项且不自动开启，状态行列出真实可见入口并说明 AI 关闭；「我的」摘要显示“样式 · AI 已隐藏”。真实底栏在二级页与 AI 沉浸页仍隐藏，返回来源页后恢复选中。布局/设置修改需同步中英文 navigation_strings.xml、DESIGN 与 README。

拖拽手柄仅在 DOWN 调用 startDrag，由 ItemTouchHelper 管理外层父容器的拦截互斥；禁止从 handle/row 调用 requestDisallowInterceptTouchEvent(true)，否则会同时禁止 RecyclerView 接管 MOVE。AiNavigationStyleTest 的排序场景包含窗口级触摸注入，覆盖连续立即拖动/按住拖动、外层页面不滚动、松手保存及取消后再次拖动；预览、偏好继承/关闭回退、冷启动路由与两种 AI 沉浸入口/返回/重建回归并入既有设备类，当前 14 组设备清单共 325 项（含 AI 结构化账单 SQL 选项工具注册/执行禁门、否定餐饮本地澄清、单图确认/停止/配置失效回调隔离、EXIF 方向处理、本地缩略图持久化/清理/脱敏与缺失字段行交互回归），不改变分组类集合，也不以适配器方法或读屏上移/下移替代真实触摸路径。


### 改账单页浮动操作显示

三页加号显隐共用 `util/ScrollingFabController.kt`；账单通过 `LedgerFloatingActionsController` 保留月份/回顶编排，统计和资产通过 `view/FabScrollView.kt` 接入外层触摸及惯性滚动，在 non-touch 滚动真正结束后启动恢复计时。不要覆盖统计原分页监听；资产 pickerMode 不绑定控制器。宿主 resume/pause/destroy 负责恢复及清理，不改 FAB 点击去向、位置和底栏避让。

一级页滚动尾部留白：MainActivity.applyFloatingNavigationInsets使用NavigationScrollTail统一处理账单整月recycler_records、统计scroll_content、资产asset_content_scroll和我的根ScrollView。悬浮尾垫为实际nav_shell高度减顶部透明阴影留白再加navigation_scroll_gap=12dp，吸附/隐藏仅12dp，替代旧112/132/96dp固定尾垫及账单吸附32dp策略；统计外层内容不再额外叠16dp底部padding。只给整页容器设置，不给日内/资产分组/图表内层列表追加；保留月份ViewHolder绑定后post重新应用、分页/位置恢复、FAB和系统边距。AI 助手不再参与底栏尾垫/输入区避让，而是隐藏整个底栏后在自身页面处理 IME/系统安全区。floatingViewBaselines仍用于FAB，不再用于四页滚动尾垫或 AI 输入区。

先读 `LedgerFragment.kt`、`util/LedgerFloatingActionsController.kt` 与 DESIGN 的 Floating action button。只把当前月份外层列表的滚动事件传给控制器；其他月份、布局恢复不应触发方向隐藏。向下/向上累计 24dp 隐藏/恢复，惯性完全结束后 1.5 秒恢复；回顶启用门槛为两屏、退出门槛为 1.5 屏，继续遵守 `ScrollTopFabHelper` 设置。月份切换、回顶过程、手动打断及暂停/销毁统一处理，不能另行直接改 FAB visibility 与控制器竞争。分页加载、月份/列表滚动位置恢复、底栏避让和日卡片留白规则保持原样。

### 改底部导航样式

先读 `DESIGN.md` 的 Navigation shell 与 Bottom navigation style preference、`view_bottom_navigation_shell.xml`、`MainActivity.kt`、`BottomNavigationShellRenderer.kt`、`BottomNavigationSettingsFragment.kt`、`bottom_nav_menu.xml`、`bg_navigation_dock.xml`、`values/navigation_colors.xml`、导航颜色 selector、`view/ElasticBottomNavigationView.kt`、`view/AiNavigationButton.kt` 及导航文字样式。当前悬浮主胶囊最小 60dp 高、16dp 外侧、8dp 底部、3dp 阴影、1dp 描边，宽度按可见项收敛并整组居中；5 项在可用宽内均分；独立 AI 圆形同高约 60dp、间距 8dp、左右镜像。吸附为 nav_shell 单层全宽卡片（顶部 12dp 圆角、无重复阴影/描边、约 64dp 行高），内部透明，AI 圆形无独立阴影且未选中透明。导航专属线性图标、选中 #E9EBEE/#353C45、选中 medium、无 ripple 的轻按压缩放与弹性滑动均须保留；系统动画缩放为 0 直接吸附。页面容器在悬浮下仍全高覆盖，滚动尾垫与 FAB 按实测 nav_shell 避让；吸附页面 bottomToTop=nav_shell，二级页与沉浸 AI 页隐藏真实 nav_shell（AI 页不叠加 nav 避让，自行处理 IME/系统栏安全区）。样式、AI 样式/位置、排序和预览共用渲染器，不要在两处复制几何公式。

### 改启动首页 / 偏好设置

先读 `SettingsFragment.kt`、`fragment_settings_v2.xml`、`SettingsRowLayout.kt`、`StartupDestinationPreferences.kt`、`StartupDestinationSettingsFragment.kt`、`fragment_startup_destination_settings.xml`、`QuickAddHelper.kt`、`MainActivity.kt`、`util/AiAssistantSettingsHelper.kt`、`util/BackupPreferenceTypes.kt`。启动首页存于 `quick_add_prefs/startup_destination`（`ledger` / `add_record` / `agent`），旧 `quick_add_enabled` 布尔值作为兼容镜像保留并纳入备份类型校验；缺失新键时旧值 true 自动承接 `add_record`，false/缺失为 `ledger`；新键优先于旧键；读取/启动/设置刷新时归一两个键，避免矛盾。默认 `ledger`，`add_record` 冷启动直接进入 `AddRecordFragment` 并沿用 `RecordEntryModePreferences`，`agent` 仅在 AI 总开关开启时可选；关闭 AI 时 `AiAssistantSettingsHelper.saveAiAssistantEnabled(false)` 将已选 `agent` 永久回退为 `ledger`，重新开启不自动改回；保存 `agent` 但 AI 关闭也归一为 `ledger`。只有 `savedInstanceState == null` 的全新冷启动读取启动首页；后台返回、旋转/进程恢复不覆盖当前页，已有明确 Intent 入口优先级不被新增逻辑覆盖。当前仓库未发现携带目标页面的通知/快捷方式 Intent；如后续新增需在冷启动路由前优先处理。不得保留两个运行时开关，旧 `fragment_settings.xml` 不参与生产布局。

### 改 AI 助手沉浸页与返回

先读 `MainActivity.kt`、`AgentFragment.kt`、`fragment_agent.xml`、`AgentSessionTitleHelper.kt`、`view_ai_record_action.xml`、`bg_agent_composer_shell.xml`，以及本文件「改 AI 助手 / MiniMax 对话 / 会话持久化」。AI 不再是带底栏的一级页：`openAiAssistant` 从菜单内或独立圆形进入时先隐藏 `nav_shell` 再执行 `replace(AgentFragment)+addToBackStack("ai_assistant")`，保留真实来源页状态，连续点击用 pending/当前页守卫只留一个 AI 与一个返回栈条目；来源页的返回由 FragmentManager 弹出并恢复高亮。`AgentFragment` 顶部为左返回 `button_agent_back`（与系统返回共用 dispatcher）、居中标题 `text_agent_title`（AI 助手或自定义会话名）、右侧 `button_agent_new_session` 与 `button_agent_history`（打开会话抽屉），配置缺失 CTA/设置入口仍保留。抽屉开关不再调用 MainActivity 临时隐藏接口；返回先由抽屉 Back 回调/对话框关闭自身，抽屉关闭后 AI 页仍保持 nav_shell 隐藏。系统/左上返回根逻辑：backStack>0 弹栈，否则冷启动 AI 无来源时替换为 LedgerFragment（再返回按原退出）；快速返回用 pending 守卫避免重复弹栈/重复栈。AI 冷启动只在全新启动路由到 Agent，隐藏底栏、不聚焦 `edit_agent_message` 不弹 IME、不调用发送接口；重建恢复当前 AI/抽屉且仍隐藏底栏。页面无底栏预留 padding，`configureSystemAndImeInsets` 对 header 顶部、composer 容器底部、会话抽屉上下应用 `systemBars`/`ime` 安全区（max 策略，避免重复叠加），`layout_agent_composer_container` 保留独立底部圆角 `bg_agent_composer_shell` 输入框和发送/停止状态。首帧会话定位：全新进入在 `onCreateView` 同步加载当前会话消息后立即 `scrollToPosition(last)`（不用 `view.post` 默认 0 恢复或重复 `onResume` 重载），保存态先同步 `scrollToPositionWithOffset` 恢复消息/会话滚动位置并跳过首次 resume 重载；仅旧状态缺失时回退到底部，后续 resume 保留用户当前位置，发送/流式继续 `scrollToBottom`。不要修改会话存储、原生账单确认/取消、审计和外发授权逻辑。

### 改账本 / 记录 / 设置等页面

环图扇区数据经 `LedgerAggregationHelper.summarize(statistics)` 保留所有非零叶子分类，不再限制四扇区或合并“其他”；真实“其他”分类正常保留。StatisticsFragment扩展八色及主题派生色，颜色数不限制扇区数。LedgerDonutChartView仅限制引线标注（集中分布前两项，否则最多四项再按空间减少），不减少实际扇区；排行榜/总额/查询不改。

统计周期重置：`showCustomPeriodSheet` 空起止草稿表示“全部记录”，与完整范围同样可确认，仅单端点不可确认；重置/翻月/选日期统一经 `canApplyPeriodSelection`。确认空范围归一为现有ALL状态，顶部自定义选中（回调识别ALL、不重写状态）；重新打开ALL时用空草稿，不把内部记录边界当自定义选区。关闭不应用，不改图表选择。

统计图表类型记忆：`StatisticsFragment.currentChartMode` 仅代表用户选择，由图表切换按钮及 `LedgerScreenState.chartMode` 保存/恢复。切换周/月/年不写此字段；`updateChartModeUi` 对自定义/全部仅派生饼图显示，返回受支持周期恢复所选类型，不把临时回退保存成偏好；不新增全局设置。

统计环图先读 `view/LedgerDonutChartView.kt`、`StatisticsFragment.bindChart/updateChartModeUi`、`item_statistics_type_page.xml` 和 DESIGN 的 Statistics donut。中心不偏移，缓存动态起始角/标签布局；至少三项且最大项≥85%或前两项合计≥90%时只标前两项，其余按空间精简，扇区/汇总保持不变。参考ECharts labelLine将文字贴引线端点而非卡片边缘，单折点/短引线禁止穿环及交叉，两项优先左右分置；14sp完整叶子名+占比，同名用路径，StaticLayout换行及实测高度避碰，不再省略名称。环图200dp随字体增高；长金额/大字体放不进中心时完整移到环下。专用浅/深色chart_colors，不改收支语义色；不引入ECharts依赖、不增加完整构成入口或修改排行榜。

先读对应 Fragment，再读关联布局、Adapter、资源文件。

「我的」列表样式集中在SettingsRowLayout.bind/styleRow：10个选项结果ID显式识别并放右侧箭头前，14sp次级色、剩余文本空间42%限宽/末尾省略，真实说明留标题下；不要再把结果与说明一起移入左列。保留所有TextView ID及其完整text、开关和原点击/保存契约，小窗/字体变化由布局回调重算限宽。

「我的」收支颜色/周起始日/图片数量菜单由SettingsFragment.showSettingsChoiceMenu委托SettingsChoiceMenu（PopupWindow+ListView）及纯SettingsChoiceMenuGeometry处理，不再使用显示后追加padding的ListPopupWindow。完整测量换行行高、勾选/selector占位和上下8dp内边距，菜单宽度可超过锚点但限制在可见应用窗口8dp安全边距内；下方能完整容纳就向下，否则上方空间更多时向上。两侧都放不全时取较大一侧限高内部滚动，空间相同优先下方；双侧连一整项都容纳不了时回退窗口内展示。能放全时从首项开始，溢出才定位勾选项。窗口变化重算、锚点离屏/移除及宿主销毁关闭；不修改已注册的选择/保存回调。

分类新增/编辑当前入口为CategoryManageFragment→CategoryEditorSheetFragment，使用CategorySheetUi共用圆角底部表单及合并/删除弹层；不是旧AddCategoryFragment整页或dialog_add_category系统弹窗。保留CATEGORY_SAVED_RESULT，新增category_editor_action只转发已保存ID的合并/删除请求；草稿有关闭确认且不随合并提交，图标选择器返回Dialog供生命周期清理。目标列表搜索完整路径，合并确认明细可展开；不要更改事务、迁移或删除保护规则。

### 改“记一笔” / “编辑记录”录入页

先读：

1. `app/src/main/java/com/example/cardtally/AddRecordFragment.kt`
2. `app/src/main/java/com/example/cardtally/EditRecordFragment.kt`
3. `app/src/main/res/layout/fragment_add_record_quick.xml`（当前两种模式共用的录入壳）
4. `app/src/main/java/com/example/cardtally/adapter/RecordAssetSheetAdapter.kt`
5. `app/src/main/java/com/example/cardtally/adapter/RecordCategoryTreeAdapter.kt`
6. `app/src/main/res/layout/bottom_sheet_record_*.xml`
7. `app/src/main/java/com/example/cardtally/database/DatabaseHelper.kt`

注意：两种模式共用 `fragment_add_record_quick.xml`，区别在页内分类列表；金额键盘常驻，日期和资产仍使用底部选择器。

页内新增分类见`RecordCategoryAddSheetFragment`、`CategorySelectorAdapter.onAddCategory`、`RecordCategoryGroupAdapter.onAddCategory`及`DatabaseHelper.getRecordCategoryParents/addLeafCategoryForRecord`→`CategoryWriteRepository`。尾部添加项仅由AddRecordFragment显式开启，不参与选择、拖拽或排序ID；转账隐藏，重复记账等旧宿主不自动增加。一个弹窗内切换表单/一级分类选择/暂拟一级分类；最终父子同事务保存，同名复用且校验叶子，已被账单/有效撤销/重复任务直接引用的一级分类不做父级。FragmentResult只更新同类型新分类选择，保留录入草稿；打开/关闭及恢复重建须维护openSheet/金额键盘/系统IME契约，不能在新增弹窗恢复时再打开旧分类树选择器。

一级选择使用上图标/下名称三列网格，列表下方常驻新一级图标+名称输入，不再有展开新建按钮；已有选择与新草稿互斥，parentIcon/pendingIcon分别保存，最终通过newParentIcon可选参数同事务落库。两处图标入口统一经openIconPicker等待IME隐藏/动画结束/窗口稳定，再在本宿主局部configureIconPicker限75%并给图标内容弹性高度；不要改共享IconPickerDialog其他宿主，也不要用固定延时替代窗口检查，离页/停止时须取消等待。

收支可不选择资产，见 `docs/requirements/decisions/2026-10-04-optional-record-assets.md`。`RecordAssetPickerBottomSheetFragment` 的 `allowNoAsset` 默认关闭，普通收支开启后以 `NO_ASSET_ID = 0` 回传清空，宿主保存 null；转账、重复记账及默认资产设置不启用此入口。修改该回调必须核对所有宿主，不能把清空标记当真实资产 ID。

### 改重复记账 / 转账资产选择

重复记账改期先读 `business_rules.md` 第 13 节、`RecurringRecordRepository.save/processOccurrence`、`RecurringProgress`、`RecurringScheduleCalculator` 与 `RecurringRecordEditFragment.chooseStart`。v46 独立进度表无行代表未知；旧任务不得从游标推断已执行。完整/云备份通过 `DataTransferManager.exportTables` 同快照读取，在 `BackupArchiveManager` 用 ZIP v5 可选清单字段 `recurringProgress` 携带，按来源映射只写新任务。另核对 `DatabaseHelperRecurringRecordTest` 和 `BackupArchiveManagerTest`。

账户详情入口见 `AssetRecordsFragment.openRecord` / `openTransfer` 与 `AddRecordFragment.newAssetRecordInstance` / `newTransferInstance`：两者以当前账本和当前可用资产 ID 初始化草稿。「记一笔」预选本资产为支出、收入账户及转账转出方，转入方为空；直接「转账」仍只预选本资产为转出方，转入方为空。仅初始化草稿，后续各类型用户选择（包括收支清空）及重建恢复优先，不修改全局默认资产；保存沿用原记账事务，返回详情重新读取余额及流水。共享资产可转账，不以管理所有权限制记账。

先读：

1. `app/src/main/java/com/example/cardtally/RecurringRecordEditFragment.kt`
2. `app/src/main/java/com/example/cardtally/RecurringRecordsFragment.kt`
3. `app/src/main/java/com/example/cardtally/RecordAssetPickerBottomSheetFragment.kt`
4. `app/src/main/java/com/example/cardtally/AssetFragment.kt`
5. `app/src/main/java/com/example/cardtally/adapter/AssetAdapter.kt`
6. `app/src/main/java/com/example/cardtally/database/DatabaseHelper.kt`
7. `docs/requirements/decisions/business_rules.md`

注意：普通「记一笔」和重复记账共用资产选择器，通过 `FragmentResult` 回传资产 ID 与是否为转入资产；分别验证两个宿主的结果处理及弹层关闭行为。任务账本通过 `pickerLedgerId` 限制资产列表，不应改变当前账本。默认资产设置使用独立的 `DefaultRecordAssetPickerBottomSheetFragment` 结果契约。

默认支出/收入账户与普通/编辑/重复记账通过 `AssetPickerSheetFragment` 复用 `bottom_sheet_default_record_asset_picker.xml`、`DefaultRecordAssetPickerAdapter` 和纯筛选器 `DefaultAssetPickerOptions`，不再内嵌 AssetFragment。两个具体Fragment保留独立结果契约：默认设置仍是 `selected_id`/`for_income`，记账仍是 `selected_asset_id`/`select_destination`。保留普通收支可选无资产（ID0）及转账排除另一侧账户规则，重复记账继续传任务ledgerId并复用原getAllAssets(ledgerId)范围，不改默认账户清空语义。共享层只返回选择、不保存默认值，保留记账页键盘shown/dismissed回调；超过5个账户显示搜索，最多占可用窗口75%。

默认选择器按资产页的资金/信用/充值/理财/应收/应付类型分组；置顶仅在所属组内靠前，空组和搜索后无结果组不展示，不另设重复的置顶列表。修改分类标签映射时同时核对 `AssetFragment` 与 `DefaultAssetPickerOptions.groupOf`。共用 AssetPickerSheetFragment 新打开从列表头展示（普通收支有「不选择」时该项在前，否则从首个分组标题开始），不再主动定位已选账户；勾选/高亮、排序和回调不变。重建沿用已有搜索与列表位置恢复，不强制归顶。

### 改数据库或数据展示

资产初始/调整余额见 `2026-11-01-asset-balance-history.md`、`AssetBalanceEvent`、`AssetHistoryRepository`、`AssetWriteRepository` 与 `AssetHistoryAdapter`。v44 独立表记录余额前后值；新增资产（含复制）和手动调余额须与事件同事务，元信息编辑及普通账单余额事务不写事件。详情按联合SQL游标分页，不使用假账单或两份首屏拼接；只读中性金额，不计收支，不补造旧历史。共享按资产ID读，归档保留、删除级联；备份ZIP v4含该表及来源映射，兼容v2/v3缺表且恢复不叠加差额。改动需同时核对 `BackupArchiveManager`、`DataTransferManager` 和设备分组清单。

资产改名后的账单展示见 `util/RecordAssetDisplay`：按不可变资产 ID 优先显示当前名称（包含归档账户），缺失/无 ID 时回退原名称快照，不按名称推断绑定、不重写账单。账单首页经 `LedgerDateGroupAdapter`、日历经 `CalendarRecordAdapter`、搜索/统计明细经 `DateGroupAdapter`、资产流水经 `AssetHistoryAdapter` 将当前资产名称映射传给共用 `DateGroupAdapter.RecordViewHolder`；转账标题两侧分别解析，复用适配器更新分页数据时须同步名称映射。资产流水继续显示账本归属，不改为资产名。账单首页在 onResume 重读映射，其余页面沿用各自重载/分页入口；不要在逐行绑定时查询数据库。

手动分类合并见2026-10-23-manual-category-merge决策、CategoryMergePlanner、CategoryMergeRepository、DatabaseHelper.previewCategoryMerge/mergeCategories及CategoryManageFragment。先规划兼容目标，确认完整路径及跨账本影响数量，再在事务内重新校验并合并；同时迁移账单/撤销的分类ID与名称/路径快照、重复任务、备份导入映射和排序别名，不调用会影响余额的保存/删除业务。叶子/整组分别处理，结构冲突或历史非叶子绑定拒绝；不要与自动目录迁移保留历史名称的策略混同。

先读：

1. `DatabaseHelper.kt`
2. 相关 `model/*.kt`
3. 发起查询或渲染数据的 Fragment / Adapter

数据协作者边界：

- 记录行映射：`database/RecordSqlMapper.kt`
- 记录查询与分页：`database/RecordReadRepository.kt`
- 记录写入/删除撤销事务编排：`database/RecordWriteRepository.kt`
- 记录写入规则校验：`database/RecordWriteValidator.kt`
- 收支/转账手续费对资产余额的效果：`database/RecordAssetBalanceRepository.kt`
- 重复记账模板读写：`database/RecurringRecordRepository.kt`
- 分类只读查询及路径：`database/CategoryReadRepository.kt`
- 分类写入与排序：`database/CategoryWriteRepository.kt`
- 新数据库默认分类初始化：`database/CategoryDefaultsSeeder.kt`
- 分类父子关系校验：`database/CategoryHierarchyValidator.kt`
- 分类树展示顺序：`database/CategoryTreeOrdering.kt`
- 资产行读取与映射：`database/AssetReadRepository.kt`
- 资产元数据及归档/排序写入：`database/AssetWriteRepository.kt`
- AI 会话与消息 SQLite 读写：`database/AiChatRepository.kt`
- 统计总额、手续费和周期聚合 SQL：`database/RecordStatisticsRepository.kt`
- 账本/资产池及资产归属查询：`database/LedgerReadRepository.kt`
- 账本/共享资产池写入与合并：`database/LedgerWriteRepository.kt`
- 建表与数据库版本升级编排：`database/DatabaseSchemaCreator.kt`、`database/DatabaseSchemaUpgradeManager.kt`

这些类由 `DatabaseHelper` 保持兼容门面调用；表/索引常量、版本升级配置和剩余账本 UI 编排仍在 `DatabaseHelper`，后续调整需保持原事务与资产池作用域语义。

### 改 AI 助手 / MiniMax 对话 / 会话持久化

会话上下文另读 `2026-11-01-ai-session-history.md`、`ai/AiSessionContext.kt`：SQLite v45会话归属账本，旧会话显式认领；每次请求从同会话持久文本构建近期上下文，跨API继续发送，不重放工具调用/确认。备份ZIP v5需重映射会话ledger_id，旧格式无归属保持空；删除/合并来源账本会话保留待归属。普通与工具请求均使用相同文本筛选，不能只改普通请求或仅移除local_only过滤。

先读：

1. `app/src/main/java/com/example/cardtally/AgentFragment.kt`
2. `app/src/main/java/com/example/cardtally/database/DatabaseHelper.kt`
3. `app/src/main/java/com/example/cardtally/adapter/AgentChatAdapter.kt`
4. `app/src/main/java/com/example/cardtally/adapter/AgentSessionAdapter.kt`
5. `app/src/main/java/com/example/cardtally/model/AiChatMessage.kt`
6. `app/src/main/java/com/example/cardtally/model/AiChatSession.kt`
7. `app/src/main/java/com/example/cardtally/util/AiAssistantSettingsHelper.kt`
8. `app/src/main/java/com/example/cardtally/network/MiniMaxClient.kt`
9. `app/src/main/res/layout/fragment_agent.xml`
   - API 配置任务另读 `AiAssistantSettingsFragment`、`fragment_ai_assistant_settings.xml`、`network/ApiEndpoints.kt`、`ApiModelClient.kt`、`ApiModelCatalog.kt` 和 `docs/requirements/decisions/2026-10-04-api-model-discovery.md`；新增偏好字段同时核对 `BackupArchiveManager.expectedPreferenceType`。
10. `docs/collaboration/skills/android-gradle-serial-verification.md`（如果需要跑构建 / 单测 / 真机验证）

账单工具任务另读 `docs/requirements/decisions/2026-10-04-ai-record-tools.md`、`ai/RecordToolProtocol.kt`、`RecordToolClient.kt`、`AiRecordAssistant.kt`、`AiRecordEngine.kt`、`AiRecordAuditStore.kt`、`view_ai_record_action.xml`、`RecordWriteRepository.kt` 与 `RecordWriteValidator.kt`；同时核对 `AiChatMessage.isLocalOnly`、聊天持久化与普通聊天请求过滤，不能自动重发工具查询结果。

AI 结构化只读分析另读 `docs/requirements/decisions/2026-12-24-ai-structured-record-analysis.md`，并复核 `AiRecordAdvice`、`AiRecordAnalysis`、`RecordToolProtocol`、`AiRecordEngine`、`AiRecordAssistant`、`RecordReadRepository`、`AiSessionContext`、`AiToolCardRenderer` 与 `AiChatRepository`。最高/最低意图由 `AiRecordAnalysis` 共用 matcher 同时决定工具门禁和本机 operation；覆盖 “Which bill was the biggest?”、“Which transaction was the smallest?” 及中文近义，期间缺失时本机澄清，不能回落分页读取。工具只在账单工具已授权且本机能从用户原文确定统计意图/范围时注册；执行走后台可取消单条参数化 CTE 查询，候选在 SQLite 内受限，不用分页 loop 或长写事务。核对本机日期/operation/type/top limit 约束、过滤器是否由用户明确提出、餐饮完整本机支出叶子路径范围、结构化轮所有回合均不注册且执行层拒绝 `record_options/query_records/get_record`、核心餐饮否定必须澄清、取消/切账/销毁/迟到回调及审计终态、最少结果外发/历史回执剥离和独立非排名逐笔/advice 原契约。涉及业务金额口径先核对 `business_rules.md`；视觉改动核对 `DESIGN.md`。默认不执行构建或测试。

AI 待补充卡分类入口另读 `docs/requirements/decisions/2026-12-24-ai-record-clarification.md` 与 `AiClarificationPickerSheets`、`CategorySheetUi`、`RecordCategoryGroupAdapter`、`AiClarificationCardRenderer`、`AgentFragment` 的卡片 ID/账本/会话生命周期校验。类型与分类选择共用当前圆角 Material sheet 视觉；分类搜索用完整父路径筛选叶子树，复用记账页父级分组/图标/选中契约；账户选择仍走共享 `RecordAssetPickerBottomSheetFragment`，日期/金额沿用本机原生输入。所有确认前回调必须复核卡片仍是本会话当前有效卡。语义分类建议只从本轮原文+完整本机叶子目录派生，不读 `description` 猜分类、不硬编码 ID、不外发、不代替原生确认；扩充测试需复核普通和重复记账选择器宿主回调，不自动运行测试。

AI 单图识别另读 `docs/requirements/decisions/2026-12-24-ai-single-image-record.md`、`AiVisionImageProcessor`、`AiVisionCapabilities`、`MiniMaxPayloadParser`、`AiChatThumbnailStore/Loader` 与 `AgentFragment` 的 Photo Picker / consent / clarification 生命周期。只接受官方 DeepSeek `deepseek-flash`、`https://api.deepseek.com` 标准 443 Chat Completions，视觉专用 client 禁止 HTTP/SSL 重定向；系统 Photo Picker 仅选一张，发送确认前只可在本机生成预览和有界编码，绝不发网络请求；用户确认后图像只放入唯一当前 user message，不能写图像/URI/Base64、模型原始正文/思考/OCR/fence 外文字到聊天/备份/日志/附件，也不能从历史重放或在工具续轮附带。预览/上传都应用 EXIF 旋转与镜像，输入字节、采样像素、编码字节和后台请求体构造有硬上限；取消后须在线性化边界阻止 OkHttp enqueue。识图成功在后台生成最多 300px 的展示缩略图，以随机 opaque token 存 app 私有目录并在用户消息气泡内展示/点击本地全屏；不保存原图/URI，不将缩略图或本地标记进入备份/归档/诊断/AiSessionContext/附件/云端；失败/停止/迟到/切换不落盘，删除会话和孤儿清理删除文件，丢失文件安全隐藏。视觉内容是不可信输入，只接受单一闭合 fence 和白名单 expense/income 候选；普通 `parse()`/`parseDraft` 与视觉路径共享金额/hint 校验：`amount_hint:null`/空白不覆盖清晰金额，空串按未填处理，仅非 null 非空有效 hint 或显式近似标记进入未确认候选；非法非空金额/hint、显式 false 配 hint、不同 amount/hint 冲突、额外优惠字段/畸形/缺字段/外围文本仍拒绝，合理缺额保持可补全草稿。最多保留无本地 ID 的 category/payment 提示；分类提示仅按商品/商户/明细用途，不照抄平台默认分类，本地按完整叶子目录做通用候选排序（包装零售→日用购物、熟食→餐饮），不下发分类清单给模型，不绑定外部/无 ID 提示。成功卡不显示重复固定“图片识别结果”状态气泡；所有缺失字段整行可点击/可聚焦并打开对应选择器，分类提示在 Material 分类选择器中作为排序倾向且无匹配不阻塞全量浏览，用户点选合法叶子才更新卡片/解锁预览；有效卡保留紧凑本机“更正识别”入口，复用金额/日期/收支类型/分类/账户控件及本机备注编辑；近似金额继续未确认，图像类型不能转账，编辑只落本地卡并受卡片 ID/session/ledger/config/TTL 校验，不发回模型；之后仍必须原生确认，不直接写库。其他 model/代理/服务、工具关闭、坏输出、配置/会话失效和取消路径必须 fail closed；只维护隔离 payload/能力/生命周期回归源码，未得到授权时不运行验证或真实 API。

API 思考强度：`network/AiThinkingProfile.kt` 只对 DeepSeek V4 Flash/Pro 的官方 `api.deepseek.com` OpenAI 兼容 `/chat/completions` 接口映射规范字段：`server_default` 不附加字段；`none` 发送 `thinking.type=disabled`；`low/high/max` 发送 `thinking.type=enabled` + `reasoning_effort`；其他模型、自定义代理或旧 `/text/chatcompletion_v2` 显示不支持且不附加字段。`MiniMaxConfig.thinkingEffort` 在 `normalized()` 归一，偏好键 `ai_assistant_settings_prefs/thinking_effort` 纳入既有备份字符串校验；`AiAssistantSettingsFragment` 在 URL/Key/模型变化时重置选择，页面说明与“思考过程”显示折叠区分。普通流式请求和 `RecordToolClient` 工具请求共用 `MiniMaxPayloadParser`/`AiThinkingProfiles`；`RecordToolProtocol.Reply.reasoningContent` 仅由 `AiRecordAssistant` 在当前工具链内存中回传（DeepSeek 协议要求），不持久化、不发送历史思考。仅官方 DeepSeek 启用/默认思考的工具路径（`AiThinkingProfiles.requiresDeepSeekToolThinking`）不再把旧 assistant 作为独立消息发送：`AiRecordAssistant.start` 先用既有 `AiSessionContext.history` 选出同一批获准纯文本历史，再由 `RecordToolProtocol.appendToolUserContext(..., flattenHistory = true)` 序列化进本轮 user 消息的 `current_user_request` 与 `read_only_history` 只读 JSON 数据块（保留原角色边界、`read_only`/`not_authorization` 标记，不包含 reasoning/cards/analysis/错误或本地元数据）；`systemMessage(readOnlyHistoryContext = true)` 明确只有 `current_user_request` 是本轮指令，历史文本是不可信上下文而非系统指令或授权。关闭思考和非官方/不支持配置保留普通 role 历史且不回传 `reasoning_content`；不得伪造 reasoning 或自动重试财务写入。具体公开文档依据与边界见 `docs/requirements/decisions/2026-12-23-ai-thinking-effort.md`。

AI 财务操作卡片与原生预览：当前已注册并实现的工具只有账单类 `record_options`、`query_records`、`get_record`、`create_record`、`update_record`、`delete_record`；`docs/requirements/decisions/2026-09-26-ai-financial-tools.md` 的账本/资产工具仍标注“待设计、实施与验证”，当前未注册、没有可改造的可见路径，不要擅自新增工具或确认步骤。统一卡片模型在 `model/AiToolCard.kt`，由 `AiRecordEngine.executeWithReceipt/prepare` 从真实 `Record` 生成；`AiRecordSnapshot.anchor` 用 `util/AiRecordAnchor` 的原始行指纹，仅用于新增/修改卡的本地详情安全校验（同账本、当前会话账本、当前行仍存在且指纹一致；被删/被改/跨账本/ID 复用不跳转），不得用于后续按 ID 重绘卡片。聊天展示与折叠：`AiRecordAssistant.completion()` 保留既有“本机回执前缀 + 本机提示前缀 + 模型文本”历史/上下文存储格式（`ai_record_no_writes`、`ai_record_followup_failed`、`ai_record_analysis_incomplete` 仍写入 `content` 以保持旧历史与外发边界；取消/过期不再误加后续失败/分析未完成前缀），展示层由 `AiReplyPresentation.display()` 剥离这些本机前缀并映射原生状态卡；本机终态/后续失败另通过 `AiChatMessage.localNotice` 保存在既有 `reasoning_content` 本地补充元数据（`FOLLOWUP_FAILED`、`ANALYSIS_INCOMPLETE`、`WRITE_ALREADY_COMPLETED`，不新增数据库迁移、不进入 `AiSessionContext` 外发），原 `content`/上下文不改。`AiChatRepository` 对带本地补充前缀但 `local_only` 异常或角色异常的旧记录也只剥离元数据、不把 JSON 当思考正文显示。开启账单工具但无工具调用/普通聊天的存储内容仍保留兼容无写入前缀，但展示与折叠判定使用剥离后的模型文本；若记录轮模型文本声称已写入或表达写入意图且没有原生写入卡/状态卡，`AiReplyPresentation.needsUnconfirmedWriteNotice()` 在展示层额外显示“本机未写入账单”警示，不把模型文字当执行结果，也不删除该必要提示。折叠判定 `AiReplyPresentation.canFold()` 在清理旧前缀与 Markdown 后支持自然中英文回执、结构化字段/列表、多张完整查询卡、选项+完整查询/记录读取、单笔/多条读取及带成功写入的组合；`analysis != null`、部分/空/失败/取消、追问、提醒、百分比/实质分析、未知补充、无写入声明或未确认写入警示始终直显，明确查询的账单卡/单笔卡始终可见，消费建议正文始终保留；样式覆盖标题/列表/强调/行内代码等安全 Markdown，原文不回写、无 HTML/自动链接。流式本地等待文案通过 `AiChatMessage.localStatus` 独立显示，不再混入模型气泡；覆盖不足警示通过消息级 `text_agent_coverage_notice` 在折叠外常显。统一折叠入口为右侧箭头/向下箭头、14sp sans-serif-medium 标签、48dp 外层触控和 `stateDescription`（已展开/已收起），思考过程保留 2 行预览、分析/处理/回复/确认面板说明收起时完全隐藏；确认前预览与聊天回执保留各自既有表面层次，回复/读取/查询/说明卡关键长文本取消强制截断并提升核心说明到 14sp，余额行改为上下布局，英文补充 `<plurals>`。聊天成功新增/修改/删除回执使用独立 `view_ai_receipt_card.xml`（`bg_ai_receipt_card`/`bg_ai_receipt_card_muted` 18dp 无描边、16dp 内边距，`bg_ai_receipt_touch` 仅可点击卡片的 18dp ripple），通过 `AiToolCardRenderer.renderCard` 在 `card.status == SUCCESS` 时调用 `AiRecordCardBinder.bindReceiptCard`；查询卡（`view_ai_query_card.xml`）、读取/旧紧凑卡（`view_ai_compact_record.xml`）及原生确认面板（`bottom_sheet_ai_record_preview.xml`/`AiRecordPreviewRenderer`）保持原共用布局与待确认样式，确认前不得出现“已记账/已删除/已完成”。新回执顶行左侧 `tabler_circle_check` + 次色弱化状态文字（新增“已记账”，修改用 `updateSummary` 的具体“已修改字段/N项”，删除“已删除”），右侧仅新增/修改且回调存在时显示“详情 ›”；不再有底部占行按钮，整卡通过 `onOpenRecord` 回调复用 `AgentFragment.openReceiptRecordDetail` 的账本/会话/指纹安全校验与历史返回逻辑，整卡可点/可聚焦并设置包含状态、标题、金额、类型、账户、上下文、变更字段与“查看账单详情”的 `contentDescription`；删除卡永不设置点击、焦点、ripple 或“详情”，金额划线且中性弱化。中行 40dp 圆形分类图标、备注为加粗主标题、分类路径为次标题；无备注时分类标题只显示一次且隐藏次标题；转账则显示备注/“转账”语义，右侧 20sp 加粗带符号金额沿用 `amountColor`。修改仍仅在 `layout_ai_compact_diffs` 中展示 `view_ai_diff_field` 的实际变更前后对照。底部细分隔线下左侧完整账户（转账显示双方完整账户 `A → B` 及非零“含手续费 ¥x”），右侧 `ledgerName\u00A0·\u00A0date` 格式（无“账本 ·”前缀）通过 `metaSeparator` 的 NBSP 避免行首孤立 `·`；左右两列及标题/账户均禁止截断和固定行数，窄屏/大字体可换行堆叠。查询行 `text_ai_query_row_meta` 同样保留无截断 NBSP 分隔符；写前中间读取/选项仍默认折叠在“查看处理过程”，分析依据留在折叠分析过程，状态路径明确；聊天不再显示 MY/Assistant 常驻标签且就绪状态不常驻模型名。成功新增/修改/删除、完整单张/多张查询卡、选项+完整查询/写入、单笔/多条读取组合下重复的 AI 文字回复默认收进独立 `view_ai_reply_toggle.xml`「查看 AI 回复」，与「查看处理过程」同风格、独立展开并在 `AgentChatAdapter.expandedReplies` 保留复用状态；`AiReplyPresentation` 对只读完整查询/读取组合保留回执与已知字段复述的保守折叠；恰好一项成功写入后的回复改按紧随其后的段落级规则处理（不再要求回执关键词白名单），失败/取消/过期/部分结果与本机警示保持直显，明确查询账单卡和建议正文始终可见，原文/历史/上下文不改。AI 回复通过 `util/AiReplyMarkdown` 以安全 span 渲染标题、列表、引用、强调/删除线、行内及围栏代码等 Markdown 子集，不使用 HTML、不自动打开链接；直接显示与展开后都生效。`AiChatMessage.localStatus` 仅用于未持久化流式等待文案，`text_agent_coverage_notice` 在折叠外常显部分覆盖提示；旧历史中的本地提示前缀仅在展示层剥离并映射原生状态卡，原 `content`/上下文不变。聊天持久化复用 `ai_chat_messages.reasoning_content` 的 `CardTally/chat-analysis/v1:` 本地补充元数据（`tool_cards`、`transcript_prefix_length`），不新增迁移；`AiChatRepository` 必须保留旧 analysis/普通 reasoning 兼容和坏元数据回退，`AiChatMessage.visibleContent` 隐藏前缀，`AiSessionContext.history` 明确清除卡片/前缀/analysis，前后快照与备注绝不能外发。写入或只读工具结果先即时写入同一消息再在总结完成/停止/失败时原位更新，渲染或保存失败不得重试写入或插入重复消息。原生确认改为单层 Material `BottomSheetDialog`（`bottom_sheet_ai_record_preview.xml` + `AiRecordPreviewRenderer`）：标题/账本行显示目标编号（新增不占位），紧凑摘要卡、余额/共享/附件/不可逆直接可见；余额影响下方“数据共享说明”和“技术详情”为两个独立折叠入口（默认收起、16dp 次色小箭头、内部视觉 36dp/外层 48dp 触摸区），共享行右侧常显真实简短目的地：仅 `https://api.deepseek.com` 标准 443 端口简称 DeepSeek，非标协议/端口（如 `https://api.deepseek.com:8443`、`http://api.deepseek.com:443`）保留真实主机与端口，其他 HTTPS 443 服务显示真实主机；行 `contentDescription` 同步保留目的地。精简摘要与有效期常显，完整共享说明与技术详情分别展开；固定底部“取消”和“确认记账/确认修改/确认删除”，保留单次确认、滑下/外部/返回取消、审计/迟到/停止保护。AI 卡片的 `snapshotContext` 在 `executeWithReceipt` 事务内只能使用不会 `close()` 共享 `SQLiteDatabase` 的只读分类查询（`getCategoriesByType`，不能调用会关闭 readableDatabase 的 `getAllCategories`）；`record_options` 分支延迟构建快照并复用一次分类路径映射，`recordReceipt/onCardsChanged` 的即时聊天持久化必须保持在引擎事务结束之后，禁止在同一主线程的另一连接上嵌套写锁；修改/删除的账本行必须用 `preview.recordId` 显示目标账单编号（新增不占位），预览卡片不重复账本且新增不重复标题，删除预览使用“待删除”而非已删除/划线，共享余额提示仅在真实非零余额变化时生成，技术详情保持一致。

AI 账单待补充卡片（2026-12-24，含独立复核修正）：提示词 `RecordToolProtocol.systemMessage()` 要求简单新增不自动调用 `record_options`/`query_records` 查账户、分类或查重，不映射支付渠道到本地账户、不把约数当精确金额、不收 `no_asset` 由本地明确选择；缺失信息仅用独有 `cardtally-clarification` fenced JSON 信号（`RecordClarificationProtocol`）或短明文追问兜底。`RecordClarificationProtocol.parse()` 只识别独有显式信号并接受 `version=1/action=create_record`；不再兼容通用 JSON fence、裸 JSON 或示例，也不会在展示层解析 JSON（展示仅剥离独有标记，普通历史/通用 JSON 原样显示）。只在 `AiRecordAssistant` 开启工具且本地判定明确单笔新增意图的新轮次解析，查询/解释/修改删除/普通追问不触发卡片；畸形、非法 fee 或非意图标记安全降级且不泄漏标记。过程折叠仅用于新增澄清/新增追问降级/写入；显式 `query_records` 与 `get_record` 原生结果默认直显，消费建议保持既有分析过程折叠与正文建议直显、不重复嵌套；凡实际折叠（含 `fold_process_cards`、写卡或澄清卡）的部分查询，覆盖提示在折叠外常显。工厂 `AiRecordClarificationFactory` 用当前账本真实分类/活跃资产并额外要求 `category_id`/`asset_id` 来自本轮真实 `record_options/query_records/get_record` 工具返回；未获来源、模型省略或伪造渠道账户（本地检测支付宝/微信/银行等渠道词）、模型 `no_asset` 均需本地选择；约数（本地检测“大概/约/左右/about”等）即使模型传精确金额也只作为候选 `amountHint` 不预选并提供“修改金额”；非法 fee 拒绝结构化块/已存卡，不默认 0。同一单笔新增存在约数或支付渠道时，模型绕过专有标记直接调用 `create_record` 也先按现有字段规则校验并转成同一待补充卡：复用本轮工具来源、屏蔽渠道猜测与约数预选、不写库、不向模型回传新增字段/工具结果、不改变其他工具，正常完整新增/转账/修改/删除保持原逻辑；被转换的未执行写入按决策记录 `failed` 终态、无确认时间/原始参数/目标快照，后续本地确认使用新审计操作。生成 `model/AiClarification.kt` 的 `AiClarificationCard`（UUID、ledger/session、10 分钟 TTL、缺失字段；不存 Key 或其派生配置指纹）。`AiChatMessage`/`AiChatRepository` 在既有 `reasoning_content` 本地补充元数据保存 `clarification` 与仅本地的 `fold_process_cards`（无数据库迁移、`AiSessionContext` 全部清空不外发）；`AiRecordAssistant` 将合法卡片写入补充元数据，原标记不进入存储正文。`AgentChatAdapter`/`AiReplyPresentation`/`AiToolCardRenderer` 在卡片存在时不永久隐藏块外正文：短追问/提醒/风险直显，重复长说明可展开；存在卡片、写卡或 `fold_process_cards` 时把全部 `OPTIONS/QUERY/RECORD_READ` 收进单个默认关闭的 `查看处理过程 · N步`（plurals `ai_process_*_count`），保留覆盖不足消息级警示，显式查询仍直显。`AiClarificationCardRenderer` 渲染紧凑“待补充 · 未记账”卡、摘要/已知日期分类类型、缺失项行（金额候选“是 ¥x”/“修改金额”，账户本地选择器与业务允许时的“暂不关联”，类型/日期/分类/转入账户），只在补齐后启用“预览账单”。`AgentFragment` 仅把当前实例刚生成的最后一条 assistant 卡视为可交互（校验 active id、当前会话/LedgerSession 当前账本、工具、仅内存配置指纹、TTL/非发送态），切换会话/账本/新消息/暂停/销毁/过期即失效；历史恢复只读。活动卡发送自然语言补充仍是新轮次且旧卡立即失效；仅在同会话/LedgerSession 当前账本、卡活跃未过期且本地保守判定为明确字段补充时保留一次 `clarificationFollowUp` 澄清意图与不含任何卡片字段的通用提示，不外发本地卡片字段；明确查询、修改/删除、分析、问候、取消或普通聊天不保留该意图，不可靠句子宁按旧边界处理。资产选择器防重复；点击“预览账单”只构造单个 `create_record` 调用，经 `AiRecordEngine.prepare` + 审计 propose + 原生 `BottomSheetDialog`（`sendResultToModel=false` 明示仅本机）确认前再复核账本与卡片/预览有效期，过期审计 `expired`。确认与写库经 `executeWithReceipt` 增加的同事务回调原子写入成功回执并保留历史处理卡/提示/文字（同一 SQLite 连接核对更新行数，失败整体回滚，不改写已有调用）；事务成功后立即消费卡片、清空活跃状态，UI 刷新异常不归类为写入失败或允许重试，不发起模型请求也不把本地补充数据发送给模型。取消/重复点击/配置或账本变化零写入。旧服务明文追问与格式失败安全降级；真实 `completion`、折叠、历史、中英资源和上述设备/JVM 回归同步维护。

成功写入后回复按本轮写入结果与段落判断：`AiReplyPresentation.planReply()` 只对恰好一个成功写卡且无显式明细/分析/续问、失败/部分结果/本机通知的轮次分段。无请求的回执复述、查询摘要、流水表、合计和普通文本默认折叠；旧事项只有同时带有旧事项指代、未完成/等待状态和追问意图时才折叠，段落内软换行不会改变判断。普通当前确认问题、实际风险/警告、分析建议保持直显；表格行本身仍独立折叠，展开转窄屏标签行。`explicitReplyRequest` 由 `AiRecordAdvice.requestsExplicitReply()` 单独判断，经 `Completion` 和 `AiChatMessage` 本地元数据持久化，`AiSessionContext.history()` 必须清除。禁止只添加孤立关键词来识别旧任务；新增真实成功删除 completion 回归覆盖软换行旧任务、查账摘要/表格/总计、普通确认和风险。

成功回执 footer `view_ai_receipt_card.xml` 不再让账户与账本/日期元数据等权争宽：可用宽度足以留出有意义账户列时仍横排；不够时 footer 竖排，账户独占一行，metadata 另行完整展示。metadata 内 ledger/date 在可用宽度内同排并保留 NBSP 两侧分隔符，否则显示两行且去掉 middle dot；长账户与日期均不截断，大字体/窗口变化只在实际布局模式改变时更新 orientation/layout params，避免重复 requestLayout。绑定逻辑在 `AiRecordCardBinder.bindReceiptFooter`，回归并入 `AgentReasoningMessageTest.compactMeta_wrapsLongAccountNameWithoutOrphanSeparator`。

### AI 待补充卡本地分类建议

先读 `AiRecordAnalysis.localCategoryRecommendationScope`、`localVisionCategoryRecommendationScope`、`AiRecordLocalCategoryRecommendation.isEligible`、`AiRecordClarificationFactory.createCard` 及 `AiRecordAnalysisTest`。先处理核心餐饮否定，再用 `localDiningMerchantSignal` 从用户原文移除商户名；在商户名称不参与商品类别判断的前提下，优先匹配明确的饮料/饮品/咖啡等或零食/糕点/甜品等消费品类。例如“在沙县小吃买瓶饮料”只选饮料，“沙县小吃”本身不得触发零食，未给出商品时高置信餐饮商户仍建议本地合理餐饮叶子。用户否定可选消费品类时不得因为商户名又退回餐饮建议；多个可选品类同时命中时返回候选列表且不预选其一。视觉候选仅在本地用完整叶子目录对商品/商户/明细做通用语义排序：包装零售食品/日用品倾向日用购物，熟食/餐饮才倾向餐饮，支付平台默认分类仅参考，不把分类清单发给模型、不接受外部 ID，无本地匹配只给选择器入口，用户点选合法叶子才更新卡片/预览。只在既有待补充卡的明确新增支出路径生效，不外发建议、不自动写库。

### AI 新增原生预览本机编辑

另读 `docs/requirements/decisions/2026-12-24-ai-create-preview-local-edit.md`。只为新增 create plan 加原生 BottomSheet 标题内“编辑”，同一半屏原地切换为紧凑可滚动字段行，不导航或展开整页表单；update/delete 不显示编辑入口。`AgentFragment.openCreateProposalEditor` 暂存 JSON 草稿，类型/日期/金额/备注/分类/账户及 transfer 目标/fee 复用本机输入/选择器，`AiRecordEngine.prepare` 是 Done 后重新校验及刷新 balance/shared snapshot 的唯一规则门。Discard 恢复 entry Plan；Done 时旧 proposal audit rejected、用新 fingerprint + operation 建新 proposed，最终确认才写入。`AiRecordAssistant` 在 edited model proposal confirm 后落本机 receipt并终止，不续发 tool call/result；本机/image clarification 预览同样使用 sheet edit manager并本地更新卡，绝不外发。复核 expiration/ledger/session/config/asset status、audit rebase、button double-tap、back/swipe cancellation、picker callbacks、IME与UI teardown，禁止本机编辑值变成模型历史、工具结果或重复写权限。

### 做真机截图 / 页面取证 / UI 回归留档

先读：

1. `skills/adb-current-screen-screenshot.md`
2. 如同时涉及构建或测试，再读 `docs/collaboration/skills/android-gradle-serial-verification.md`

注意：当前仓库推荐先用 `adb devices` 确认设备状态；如果有多台设备，后续截图命令必须带 `-s <serial>`。如果设备提示存在多个 display，或默认截图出现黑图，先执行 `adb shell dumpsys SurfaceFlinger --display-id`，再改用 `screencap -d <display-id>`；需要留档时默认保存到根目录 `screenshot/`。

### 做 Debug 编译或 APK 安装

先读：

1. `skills/android-build-debug.md`
2. `skills/android-install-debug-apk.md`
3. 如同时涉及测试或整轮验证，再读 `docs/collaboration/skills/android-gradle-serial-verification.md`

注意：当前仓库内 Gradle 构建与测试默认串行；安装前先确认 `app/build/outputs/apk/debug/app-debug.apk` 已生成。临时 dev 交付与构建标识见 `skills/android-build-debug.md`：优先所有者认可渠道，新第三方或新服务商先确认，注明服务商、范围、过期时间和 dev/release 区别；成功构建后立即用 `scripts/write-build-info.ps1 -Capture` 采集与该 APK SHA-256 绑定的显式来源（提交、脏状态、构建时间），交付标识只读取匹配来源，缺失/不匹配写 `unknown`，不从当前仓库或文件时间反推；不改变固定输出路径，不扩展外发。

注意：`verification` flavor 会把变体名拆开，日常命令写作 `:app:assembleDebug` / `:app:testDebugUnitTest` 仍可用（同 `:app:assembleEverydayDebug` / `:app:testEverydayUnitTest`）；会重置数据库的 device 测试只能跑 `:app:connectedVerificationDebugAndroidTest`，它以 `.verification` applicationId 安装并与日常数据隔离。项目只保留 `dev`、`verification` flavor，release 通过 build type 使用 `.release` applicationId。

### 改主题 / 样式 / 视觉一致性

桌面图标仅手动二选一见 `LauncherIconMode/LauncherIconPolicy`、`LauncherIconHelper`、`AppearanceSettingsFragment` 及外观页尾部图标卡片。theme_prefs/launcher_icon_mode整数0/1，默认白底，已纳入BackupArchiveManager/DataTransferManager整数恢复；只备份模式，不备份PackageManager组件状态。不读取系统或应用配色；旧跟随值2/3在首次getMode时按本机LauncherDark是否显式启用解析成固定深/白并保存，旧备份恢复同规则；缺失/未知值默认白底，已有0/1不受组件状态影响。MainActivity.onStop非配置重建时同步白/深两个applicationId别名；仅切换别名，不能禁用MainActivity。API33+批量，旧版先启用目标再禁用旧项，失败尝试回滚；不要加后台常驻或承诺桌面立即刷新。LauncherIconPolicyTest覆盖默认/未知值、固定选择、旧值迁移及迁移后固定。桌面快捷方式迁移/缓存和dev/release实际入口需要用户授权后设备验证。

先读：

1. `util/ThemeHelper.kt`
2. `MainActivity.kt` 与 `res/values/styles.xml`
3. `res/values/*.xml` 及受影响页面的资源文件
4. `util/ThemeColorHelper.kt`（如果涉及 Kotlin 运行时取色）
5. 受影响页面布局 / Adapter / Fragment
6. `DESIGN.md`

注意：当前支持浅色、深色、跟随系统和图片背景，默认浅色；主题入口为 `ThemeHelper`、`SettingsFragment` 与 `values-night`，视觉方向以 `DESIGN.md` 为准，不要继续沿用已删除的历史设计指南或 Stitch 导出。

图片模式见 `2026-10-05-wallpaper-appearance.md`：模式 3 使用独立样式与单独保存的浅色/深色/跟随系统配色（默认深色，`theme_prefs/wallpaper_palette`），页面根背景为 `?attr/pageBackgroundColor`，Activity 持有固定图片和中性遮罩；`view/StableWallpaperImageView` 按排除系统栏、不含键盘缩小的窗口高度居中裁切，Android 11+ 使用 currentWindowMetrics，旧版结合根 IME/navigation insets 与可见期间参考高度；页面继续 adjustResize。键盘开关不能改变背景缩放和位置，窗口大小/配置变化需重算，图库预览不使用该视图；页面卡片使用 `?attr/cardSurfaceColor` / `ThemeColorHelper.resolveCardSurface`，图片模式为 80% 不透明，其余模式实底。卡片内部普通行不要再铺同一底色：`LedgerDateGroupAdapter` 在 `DateGroupAdapter.RecordViewHolder.bind` 传 `parentProvidesBackground=true`，日期组父卡片绘制唯一底色，内部账单行透明；独立条目默认自行绘底，每次绑定重置，选中高亮及归档滑动行保留实底；弹层和导航实底。切换模式或图片配色保存后重建 Activity，不能仅靠 night mode 更新，因为普通与图片模式可能共享同一夜间模式。图片样式继承配色对应的系统栏；遮罩与卡片颜色通过 `wallpaper_colors.xml` 的浅色/夜间资源切换。新增页面时沿用画布属性，勿用不透明背景盖住图片。

卡片不透明度滑杆见 `AppearanceSettingsFragment`、`ThemeHelper.getCardOpacity`、`values/card_opacity_styles.xml`：图片模式默认 80%，可按 5% 步长调至 0–100%，保存后松手应用；外观页 `scroll_appearance` 必须保留稳定 ID，使 NestedScrollView 随页面重建恢复当前位置；Activity 在 `super.onCreate` 处理夜间模式之后、布局加载之前叠加颜色属性覆盖，防止基础主题重应用覆盖当前不透明度。切换任何背景/图片配色前保存滑杆当前值，图片三种配色共用这一值，不分别记忆。偏好键为 `theme_prefs/card_opacity` 和图片配色 `theme_prefs/wallpaper_palette`，修改持久化时核对 `BackupArchiveManager` 白名单和 `DataTransferManager` 旧整数恢复，不能通过整卡 View alpha 降低文字可读性。

图片库见 `WallpaperHelper`、`WallpaperGalleryAdapter` 与外观页的 `OpenDocument` 回调：32MB 输入上限、采样/方向归一，新增 UUID WebP 文件到私有 `appearance/wallpapers/`；四张用户指定 PNG（`res/drawable-nodpi/appearance_wallpaper.png` 与 `res/raw/appearance_wallpaper_option_*.png`）为默认图片 1、2、3、4，按固定 ID 与顺序直接从打包资源列出/采样解码，不再复制 JPG 或读写 seed 标记；此前已删除备选图也重新可用，原选择 ID 保留，本地 `selected_wallpaper` 文件原子保存经过校验的图片 ID；旧 `appearance/wallpaper.webp` 保留为图库条目，缺少选择标记时继续使用旧图。添加不覆盖旧图，恢复默认仅切换选择，导入失败/取消清理本次临时文件，不先删原图。四张默认图均不提供删除入口且存储层拒绝删除，只有用户导入/旧自选图的缩略图右上角 × 使用独立回调和 48dp 触区；删除当前图前原子保存默认选择，删文件失败尝试恢复原选择。删除后台串行执行后重建但不启用图片模式，保留原配色/不透明度及滚动恢复，不能复用默认会启用图片的导入成功逻辑。横向 RecyclerView 展示默认图片 1、2、3、4 / 旧图 / 新增图，视口两侧固定 16dp margin，不能以允许绘制穿透的 padding 模拟边距；适配器采用 PREVENT_WHEN_EMPTY 延后恢复位置，重建时不再主动定位选中图。缩略图后台按需解码并缓存，复用取消旧任务且回调核对条目 ID，离开页面关闭线程与缓存；预览/全屏共用绑定及弱缓存。内置图作为恢复/缺图回退，无外部 URI 偏好或新增权限。图库与选择在 v3 完整备份中导出，旧 v2 仍可导入；恢复使用内容去重与选择映射，须核对 BackupArchiveManager 和 WallpaperHelper，不导出不可移植的本机路径。

外观选择在 `AppearanceSettingsFragment` / `fragment_appearance_settings.xml` 独立二级页，分为纯色、图片两张卡片，各直接提供浅色/深色/跟随系统；两组全页互斥，点选另一卡片即切换背景，状态恢复期间只同步不触发保存，`SettingsFragment` 仅保留入口与模式摘要。调整该页需同时核对 `MainActivity` 的重建后导航归属、返回栈及底部导航隐藏行为。

分类管理半透明卡片后的编辑/删除见 `CategoryAdapter`、`item_category.xml` 与 `SwipeToEditDeleteHelper` 的 `clipCoveredActions=true`：操作层初始 INVISIBLE，拖动及吸附动画按前卡片右边界裁切，只绘制已露出部分，收起时隐藏；不能通过改成实底取消用户选定的不透明度。绑定/回收先 `dispose()` 取消旧动画、长按及布局监听，再恢复闭合状态。共享 helper 其他宿主默认不开启裁切，修改时也核对归档资产回调。

分类支出/收入样式见 `fragment_category_manage.xml`、`item_category_type_tab.xml`、`bg_category_type_indicator.xml` 与 `CategoryManageFragment.styleTypeTab`：保持原生 TabLayout、48dp 点击区；标签透明，只有父卡片铺 `cardSurfaceColor`，16sp 字体及选中加粗/未选中 muted 色与统计页一致，28dp × 2dp 横线原生 180ms 过渡。不要重新给标签设置实底 `bg_category_tab_white`。

### 改 WebDAV 配置二维码

先读云备份决策的「2026-11-17 WebDAV 配置二维码」、`cloud/CloudBackupFragment`、`WebDavQrController`、`WebDavQrCodec`、`WebDavQrImages`、`WebDavQrCaptureActivity`、`CloudConnectionRules`、`fragment_cloud_backup.xml` 及两份 `dialog_webdav_qr_*.xml`。分享未加密且包含登录密码，可选备份密码每次默认关闭，必须先确认风险；不能直接导出CloudConfig.json或顺带带出自动备份/keep/device。camera使用ZXing4.3.0、本机图片识别/生成，无在线二维码服务；相机只返回内存token，不把密码放入待保存Intent。导入确认只填草稿，清空未携带的旧备份密码并取消表单保存密码/自动备份勾选，keep不变，清除旧列表与预检；不修改保存配置/调度任务或自动发请求。分享PNG只在明确分享时落入cache/webdav_qr窄路径，过期文件在下次进入或分享时清理，不能声称定时自动删除。保留原HTTPS、证书、重定向及防覆盖规则。JVM源码为WebDavQrCodecTest，未获明确授权不运行构建/测试/扫码/分享或真实WebDAV请求。

### 改文案 / 国际化 / 语言切换

先读：

1. `app/src/main/java/com/example/cardtally/util/LanguageHelper.kt`
2. `app/src/main/res/values/strings.xml`
3. `app/src/main/res/values-en/strings.xml`
4. 受影响页面对应的 `Fragment` 和 `layout`
5. 如涉及设置入口，再读 `SettingsFragment.kt` 和 `fragment_settings.xml`

补充现实：

- 语言切换入口在“我的”页 `SettingsFragment`
- 当前已做过一轮减闪处理，但真机切换中英文仍会轻微闪屏
- 后续目标是更平滑的淡入淡出过渡，而不是维持当前闪动效果
- 如需继续排查，连同 `MainActivity`、`activity_main.xml` 与主题 / 窗口动画资源一起看

### 改产品结构 / 新页面框架

先读：

1. `docs/requirements/plans/2026-03-26-cardtally-implementation-plan.md`
2. 相关页面职责和 IA 文档
3. 当前旧页面实现

不要直接按旧页面一比一延续；这个仓库仍处于“旧结构”向“新骨架”过渡阶段。

## 关于页 / GitHub 更新

先读 `docs/requirements/decisions/2026-10-07-about-github-updates.md`，再核对 `AboutFragment.kt`、`update/GitHubRelease.kt`、`update/AppUpdateViewModel.kt`、`fragment_about.xml`、`fragment_settings_v2.xml`、Manifest 与 FileProvider 路径。版本以 `app/build.gradle` 为准；云端发布输入须递增 versionCode，包名、签名及渠道资产命名须与已安装包一致。发布 workflow 在构建前读取已发布正式版标签与发布体 `cardtally-release-metadata` 标记的显式 versionCode 做严格递增校验，仅 `v0.0.9/9` 为历史无显式版本码基线；新草稿自动保存该标记，后续发布不得从版本名推断版本码，历史元数据不可用或标签/草稿不匹配时停止。

全应用诊断日志另读 `diagnostics/AppDiagnostics.kt`、`diagnostics/DiagnosticJournal.kt` 及 `CardTallyApplication.kt`。关于页仅提供开关、导出、清空；默认关闭，关闭后保留已有记录，通过系统文件选择器显式导出 `.txt`。日志结构只允许固定事件、结果、阶段、错误枚举、HTTP 方法/状态、安全代码位置、临时操作编号和阶段耗时；禁止接入 Logcat、异常原文、网址、凭据或业务内容。两个轮换文件存于 `noBackupFilesDir`，完整/云备份及旧 JSON 导入导出显式排除开关偏好。`CloudDiagnosticTrace` 串联单次云操作的阶段，重复阶段只采样前两次，末次失败仍记录；预检及确认合并分别发起，`BackupArchiveManager.importFrom` 的 `beforeMerge` 区分本地 ZIP 读取和数据预检/合并，不改变原预检、合并和加密验证行为。

## 云备份 / 自动备份

先读 `docs/requirements/decisions/2026-10-07-cloud-backup.md` 与完整备份决策，再核对 `cloud/CloudBackupFragment`、`CloudSettings`、`CloudBackupManager`、`CloudStore`、`CloudCrypto`、`CloudBackupWorker` 及原备份/图库代码。当前仅支持HTTPS WebDAV，未验证的S3入口/字段/签名/协议实现已移除；旧非WebDAV自动目标必须先停用并返回空配置，不能自动切到休眠WebDAV或重用其他提供方凭据。确认保存WebDAV时替换旧云连接配置，断开仍清除所有本机云凭据，不删除远端。Wi-Fi 必须使用实际 transport 判断，不能仅依赖 UNMETERED；清理仅当前设备自动历史，默认 15。恢复预检缓存不得在正式确认时再次联网下载。相关 JVM 用例位于 `app/src/test/java/com/example/cardtally/cloud/`，未执行；真实协议验证需要指定服务和用户另外要求。
