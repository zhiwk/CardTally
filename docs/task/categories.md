# 分类目录、编辑与合并

## 范围

分类目录、编辑与合并。规则定位：business_rules §2、8；merged-category-catalog、manual-category-merge。

## 必读源码

`DefaultCategoryCatalog`、`LegacyCategoryCatalog19`、`ReferencedCategoryCatalog`、`CategoryCatalogV2`、`CategoryCatalogV3`、`LegacyCategoryMappings`、`MergedCategoryMigration`、`CategoryDefaultsAppender`、`CategoryWriteRepository`、`CategoryMergePlanner`、`CategoryMergeRepository`、`CategoryEditorSheetFragment`。

## 约束

- 分类全局共享。v3 新库直接使用 18 组 68 叶目录；已有 v2 库不在打开时自动执行 v3 合并。分类页按实际精确旧路径候选显示菜单栏整理图标，单次确认后事务内重算并原子合并；取消无写入，过期或冲突整批失败/回滚。保留未知、自定义、深层与不可安全细分路径，不把同名根叶转父。旧 v2 兼容迁移继续使用冻结 v2 目录。
- v2→v3 用户整理同步全账本记录、有效撤销、重复任务 ID、备份导入映射与排序别名；更新名称/路径快照，不改金额、余额、日期、备注、附件或计划。目录状态与别名只留本机；备份严格空白种子识别兼容 19/177/v2/v3 目录。
- 手动同类型叶子/整组合并先展示完整路径与跨账本影响，事务内重验，连同名称和路径快照、映射与排序别名迁移；结构冲突、超深或历史非叶绑定拒绝。不得触发余额业务。
- 管理页底表保留 CATEGORY_SAVED_RESULT；合并/删除仅传已保存 ID，草稿不随操作提交，关闭确认并清理图标弹窗。

## 测试入口

MergedCategoryMigrationTest、LegacyCategoryMappingsTest、CategoryManualMergeTest、CategoryLegacyMergeTest、CategoryDefaultsCompletionTest、CategoryEditorSheetTest。
