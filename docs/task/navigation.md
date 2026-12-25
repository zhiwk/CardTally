# 底部菜单、排序与预览

## 范围

底部菜单、排序与预览。规则定位：DESIGN / Navigation shell、Bottom navigation style preference。

## 必读源码

`MainActivity`、`BottomNavigationPreferences`、`BottomNavigationSettingsFragment`、`BottomNavigationShellRenderer`、`BottomNavigationOrder`、`BottomNavigationOrderAdapter`、`view_bottom_navigation_shell.xml`。

## 约束

- 默认悬浮。AI 样式按显式保存值优先；缺失、未知、非字符串按既有导航键和安装更新差超过 60 秒的兼容判定区分旧用户独立圆形、新装菜单内。旧值显式落盘，navigation_compat_prefs 的解析标记不备份。
- 独立位置缺省/非法为左，切样式或关闭 AI 不清除位置或隐藏槽位，不开总开关。样式、位置、item_order 均按字符串校验备份。
- 排序存稳定英文键逗号串，去重去未知、补缺；只合并可见项，默认重置只清排序。手柄 DOWN 启动拖动，不从行或手柄禁止父拦截。移动即时预览，结束、读屏移动和退出时保存并释放。
- 预览与实际共用渲染、不同 ID；预览点击只改可恢复高亮。重建按可见 ID 恢复，仅给目标写一次 isChecked=true，禁止循环写 false 或触发跳页。二级与真实 AI 隐藏整个栏；返回还原来源。

## 测试入口

AiEntryStyleTest、AiEntryPositionTest、BottomNavigationOrderTest、AiNavigationStyleTest（含真实拖动）。
