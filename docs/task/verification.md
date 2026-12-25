# 构建、安装、测试与真机截图

## 范围

构建、安装、测试与真机截图。规则定位：AGENTS / 构建、测试与运营安全；串行验证指南 / 执行授权。

## 必读源码

`app/build.gradle`、`scripts/run-android-verification.ps1`、`scripts/verification-device-groups.ps1`。

## 约束

- 按授权环节查[编译](../../skills/android-build-debug.md)、[安装](../../skills/android-install-debug-apk.md)、[截图](../../skills/adb-current-screen-screenshot.md)。先确认 APK 来源、变体和签名，不用卸载解决覆盖失败。
- 检查 adb devices，多设备显式指定目标。保护屏幕与层级中的敏感数据。设备清单每类仅一组；区分编译、启动、执行、超时和跳过，不能用中断推断失败或用旧报告代替本次结果。

## 测试入口

[串行验证指南](../collaboration/skills/android-gradle-serial-verification.md)的「有限时验证入口」「测试结果判读时」。
