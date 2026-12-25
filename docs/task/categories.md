# 分类目录、编辑与合并

## 范围

分类目录、编辑与合并。规则定位：business_rules §2、8；merged-category-catalog、manual-category-merge。

## 必读源码

`DefaultCategoryCatalog`、`MergedCategoryMigration`、`CategoryDefaultsAppender`、`CategoryWriteRepository`、`CategoryMergePlanner`、`CategoryMergeRepository`、`CategoryEditorSheetFragment`。

## 约束

- 分类全局共享。打开旧库按目录版本一次性事务整理明确路径、补齐并标记，覆盖已完成前版的库。保留未知、自定义、深层与不可安全细分路径，不把同名根叶转父。成功后仅全空补建，不恢复用户删除/重命名项。
- 自动整理同步账单、有效撤销、重复任务 ID、导入映射；保留金额和历史名称。目录状态与幂等排序别名只留本机；严格空白种子识别兼容 19/177/144 目录。
- 手动同类型叶子/整组合并先展示完整路径与跨账本影响，事务内重验，连同名称和路径快照、映射与排序别名迁移；结构冲突、超深或历史非叶绑定拒绝。不得触发余额业务。
- 管理页底表保留 CATEGORY_SAVED_RESULT；合并/删除仅传已保存 ID，草稿不随操作提交，关闭确认并清理图标弹窗。

## 测试入口

MergedCategoryMigrationTest、CategoryManualMergeTest、CategoryDefaultsCompletionTest、CategoryEditorSheetTest。
