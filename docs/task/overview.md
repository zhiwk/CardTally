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

## 测试入口

LedgerMonthPagerTest、StatisticsPeriodUiTest、LedgerAggregationHelperTest、MainActivityFabLayoutTest、NavigationScrollTailTest。
