# CardTally Design System

> Status: canonical implementation contract for the neutral card UX and light/dark appearance
> Authority: `docs/requirements/decisions/2026-08-12-light-ux-redesign.md`, with appearance superseded by `docs/requirements/decisions/2026-10-03-dark-appearance.md`
> Picture appearance extension: `docs/requirements/decisions/2026-10-05-wallpaper-appearance.md`
> Scope: Android Views, XML, Material Components, and Stitch generation
> Supersedes for current design work: historical Stitch exports, warm purple editorial styling, and the former three-theme visual direction

根目录 DESIGN.md 与下列分册共同构成当前视觉约束。先定位页面或组件，只读相关小节；共用 token 变动再查对应基础分册。路径以仓库根为基准。

## 适用顺序

- 保持中性卡片、清晰金额层级和语义色；[Current visual baseline](docs/design/identity.md) 中明确覆盖的旧描边、阴影默认值不再适用。图片模式另按背景分册处理。
- 各页沿用共用原语；新页面先核对无障碍分册的 Primitive showcase gate。分册中原章节号、英文标题供检索，跨册引用按下表定位。

## 分册索引

- [品牌、启动图标与视觉基线](docs/design/identity.md)
- [图片背景、遮罩与图库](docs/design/wallpaper.md)
- [设计原则与禁用模式](docs/design/principles.md)
- [录入、快捷分类、账本与资产管理](docs/design/entry.md)
- [资产详情名称与计入状态标题行](docs/design/asset-detail-header.md)
- [浅深色、语义色与交互状态](docs/design/color.md)
- [字体、金额、中英文与大字](docs/design/typography.md)
- [间距、形状、图标、密度与响应布局](docs/design/layout.md)
- [Navigation shell、一级页、标题与按钮](docs/design/navigation.md)
- [Statistics donut、浮动按钮与汇总](docs/design/overview.md)
- [照片菜单、设置、转账、账单、资产与分类行](docs/design/rows.md)
- [分段、输入、键盘、底部选择器与弹窗](docs/design/controls.md)
- [聊天气泡、财务操作卡与会话](docs/design/chat.md)
- [原生确认、待补充、单图识别](docs/design/ai-preview.md)
- [骨架、错误、空态与撤销](docs/design/feedback.md)
- [动效与交互](docs/design/motion.md)
- [描边、阴影与表面](docs/design/surface.md)
- [无障碍、原语展示门槛与已知欠缺](docs/design/accessibility.md)
- [关于、云备份与启动统计](docs/design/settings.md)
- [Bottom navigation style preference、启动首页与沉浸 AI](docs/design/preferences.md)
