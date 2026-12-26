# 共享资产选择器与转账

## 范围

共享资产选择器与转账。规则定位：business_rules §9–11；DESIGN / Default expense/income asset picker。

## 必读源码

`AssetPickerSheetFragment`、`RecordAssetPickerBottomSheetFragment`、`DefaultRecordAssetPickerBottomSheetFragment`、`DefaultAssetPickerOptions`、`RecurringRecordEditFragment`、`AddRecordFragment`、`EditRecordFragment`。

## 约束

- 共享层只返回选择，保留键盘 shown/dismissed 和关闭回调。默认设置用 selected_id/for_income，记账用 selected_asset_id/select_destination；不得混用或改默认清空语义。
- allowNoAsset 默认关闭，仅普通收支可回传 0 并保存 null；转账、重复和默认设置均不开放。普通收支/默认资产按账本范围；归档资产从所有账本选择器、转账与重复任务候选中排除，恢复后只进入恢复时开启自动加入的账本。原生转账从全局活跃资产选择并排除另一侧。
- 按资产页类型分组，组内置顶，过滤空组，不重复列置顶。新开从头显示并保留勾选，重建恢复搜索和位置。

## 测试入口

DefaultAssetPickerOptionsTest、RecordSheetInteractionTest、RecurringEntryLayoutTest。
