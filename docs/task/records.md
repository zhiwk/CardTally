# 记一笔、编辑与页内新增分类

## 范围

记一笔、编辑与页内新增分类。规则定位：business_rules §9–11；optional-record-assets。

## 必读源码

`AddRecordFragment`、`EditRecordFragment`、`fragment_add_record_quick.xml`、`RecordCategoryAddSheetFragment`、`RecordCategoryTreeAdapter`、`CategoryWriteRepository`。

## 约束

- 标准与快速共用录入布局，分类页内切换，日期与资产用底表。弹窗、重建、输入法与常驻金额键盘共同恢复，不重开旧分类树。
- 仅显式开启的新增收支显示添加项，排除转账、拖拽、排序与选择 ID。暂拟父子最终同事务保存，同名复用仍验叶子；已被账单、有效撤销或重复任务直接引用的一级不可作父。结果只更新同类型分类，保留草稿。
- 新账单只允许当前未归档账本；归档账本退出日常选择和新增记账，过期草稿/AI 确认在写入事务复验时拒绝。删除与撤销按账单实际账本在事务内复验；归档账本被阻断时不清理过期撤销项、不改记录或余额，原生 UI 与 AI 显示阻断原因。撤销条目创建/恢复必须沿用原账本 ID，不随调用方当前账本改挂。资产详情发起记账仅初始化当前账本可用的正常资产为收支及转出，直接转账只填转出，转入留空。归档资产不可创建新账单；恢复后按每本账本当时的未来资产自动加入策略决定是否可用。共享可用资产不要求管理权。用户选择、清空和恢复优先，不改全局默认；返回重读余额与流水。资产回调见[共享选择器](asset-picker.md)。

## 测试入口

QuickRecordLayoutTest、EntryAmountLayoutTest、RecordAssetSelectionMemoryTest、RecordArchivedAssetEditTest。
