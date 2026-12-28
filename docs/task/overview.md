# 账单、统计与浮动操作

## 范围

账单、统计与浮动操作。规则定位：ledger-month-pager、week-start-day；DESIGN / Statistics donut、Floating action button。

## 必读源码

`LedgerFragment`、`StatisticsFragment`、`LedgerAggregationHelper`、`LedgerDonutChartView`、`LedgerFloatingActionsController`、`ScrollingFabController`、`NavigationScrollTail`。

## 约束

- 环图保留每个非零叶子，真实“其他”保留，只减标注不并扇区；不改变排行、总额、查询或引入图表依赖。
- 自定义空起止可确认成 ALL，单端不可确认，关闭不应用。重开 ALL 无选区。自定义/全部只临时展示饼图，周月年恢复用户图表选择，保留页面状态，不增全局偏好。
- 仅当前月外层滚动驱动浮动按钮，恢复布局与其他月份不触发。惯性结束再计时，切月、回顶、打断与生命周期由控制器处理；保留分页监听，资产 pickerMode 不绑定。
- 滚动尾垫只给一级整页容器；悬浮按实测栏高扣除透明留白，吸附/隐藏只留间距。月份重绑后重算，保留系统边距和位置。
- 统计自定义/周月历多日选区按行连续绘制柔和中性底，单日及真实端点反色；共享适配器仅统计宿主启用该样式，账单单日宿主不变。

## 测试入口

统计周期栏按周起始日或自然月/年计算；箭头平移周期，中心编辑当前周期。周与自定义完整范围两端及单日预览使用统计专属日期 locale 的 Android 日期骨架并保留两端完整年份；无显式语言偏好跟随完整系统 locale，显式选择优先且系统同语言时保留区域；中文范围连接紧凑，其他语言连接符两侧留空格。读屏描述与可见日期一致。月/年选择器用取消/确定滚轮，周日历点选一天后高亮整周且可翻看月份。自定义入口立即应用全部周期；只有点中心才编辑自定义范围，草稿须确认才应用。月/年锚点和应用范围随页面状态恢复；统计汇总、趋势、记录下钻共用完整日期范围。周历翻月只改变可见月份；共享日历适配器仍支持单日选择和金额显示。

LedgerMonthPagerTest、StatisticsPeriodUiTest（周期边界、全部/自定义草稿及确认；年月滚轮真实触摸、吸附、月份循环边界及取消/确认）、ScreenStateBundleTest、LedgerAggregationHelperTest、MainActivityFabLayoutTest、NavigationScrollTailTest。此交接按静态清单复核；本次未运行验证命令。
