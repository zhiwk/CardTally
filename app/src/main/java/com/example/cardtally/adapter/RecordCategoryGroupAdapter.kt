package com.example.cardtally.adapter

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.example.cardtally.R
import com.example.cardtally.model.Category
import com.example.cardtally.util.RecordCategoryDisplay
import com.example.cardtally.util.TablerIconCatalog
import com.example.cardtally.util.ThemeColorHelper

/** Expandable top-level category cards used by standard record entry. */
class RecordCategoryGroupAdapter(
    categories: List<Category>,
    selectedCategoryId: Long?,
    private val onCategorySelected: (Category) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val roots = mutableListOf<Category>()
    private val leavesByRoot = mutableMapOf<Long, MutableList<Category>>()
    private val rootByLeaf = mutableMapOf<Long, Long>()
    private val levels = mutableMapOf<Long, Int>()
    private var paths = emptyMap<Long, String>()
    private var selectedCategoryId: Long? = selectedCategoryId
    private val expandedIds = mutableSetOf<Long>()
    var onAddCategory: (() -> Unit)? = null
    var showAddCategory = true
        set(value) { field = value; notifyDataSetChanged() }
    fun isCategoryPosition(position: Int) = position in roots.indices
    override fun getItemViewType(position: Int) = if (isCategoryPosition(position)) 0 else 1

    init {
        updateCategories(categories)
        setSelectedCategoryId(this.selectedCategoryId, expandParent = true)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == 1) object : RecyclerView.ViewHolder(com.google.android.material.button.MaterialButton(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setText(R.string.record_category_quick_add); isAllCaps = false
            setIconResource(R.drawable.ic_add)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant))
            iconTint = textColors
        }) {} else CategoryGroupViewHolder(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_record_category_group, parent, false)
        )

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (!isCategoryPosition(position)) {
            holder.itemView.setOnClickListener { onAddCategory?.invoke() }
            return
        }
        (holder as CategoryGroupViewHolder).bind(
            roots[position],
            leavesByRoot[roots[position].id].orEmpty(),
            paths,
            levels,
            roots[position].id in expandedIds,
            selectedCategoryId,
            onToggle = { toggle(it) },
            onSelect = {
                selectedCategoryId = it.id
                notifyDataSetChanged()
                onCategorySelected(it)
            }
        )
    }

    override fun getItemCount(): Int = roots.size + if (showAddCategory && onAddCategory != null) 1 else 0

    fun updateCategories(newCategories: List<Category>) {
        roots.clear()
        leavesByRoot.clear()
        rootByLeaf.clear()
        levels.clear()
        paths = RecordCategoryDisplay.paths(newCategories)
        val children = newCategories.groupBy { it.parentId }
        fun visit(node: Category, rootId: Long, level: Int) {
            if (node.id in levels) return
            levels[node.id] = level
            val descendants = children[node.id].orEmpty()
            if (descendants.isEmpty()) {
                rootByLeaf[node.id] = rootId
                if (level > 1) leavesByRoot.getOrPut(rootId) { mutableListOf() }.add(node)
            } else {
                descendants.forEach { visit(it, rootId, level + 1) }
            }
        }
        roots.addAll(children[null].orEmpty())
        roots.forEach { visit(it, it.id, 1) }
        expandedIds.retainAll(leavesByRoot.keys)
        selectedCategoryId = selectedCategoryId?.takeIf { it in rootByLeaf }
        notifyDataSetChanged()
    }

    fun setSelectedCategoryId(categoryId: Long?, expandParent: Boolean = false) {
        selectedCategoryId = categoryId?.takeIf { it in rootByLeaf }
        if (expandParent) categoryId?.let(rootByLeaf::get)?.takeIf { it in leavesByRoot }?.let(expandedIds::add)
        notifyDataSetChanged()
    }

    fun getSelectedCategoryId(): Long? = selectedCategoryId

    fun moveParent(fromPosition: Int, toPosition: Int) {
        if (fromPosition !in roots.indices || toPosition !in roots.indices) return
        roots.add(toPosition, roots.removeAt(fromPosition))
        notifyItemMoved(fromPosition, toPosition)
    }

    fun parentIdsInOrder(): List<Long> = roots.map { it.id }

    fun rootIdForLeaf(id: Long): Long? = rootByLeaf[id]

    private fun toggle(categoryId: Long) {
        if (!expandedIds.add(categoryId)) expandedIds.remove(categoryId)
        notifyDataSetChanged()
    }

    class CategoryGroupViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val header: View = itemView.findViewById(R.id.record_category_group_header)
        private val parentIcon: ImageView = itemView.findViewById(R.id.image_parent_icon)
        private val parentName: TextView = itemView.findViewById(R.id.text_parent_name)
        private val selectedChild: TextView = itemView.findViewById(R.id.text_selected_child)
        private val expandIcon: ImageView = itemView.findViewById(R.id.image_expand)
        private val childrenContainer: LinearLayout = itemView.findViewById(R.id.children_container)

        fun bind(
            parent: Category,
            children: List<Category>,
            paths: Map<Long, String>,
            levels: Map<Long, Int>,
            expanded: Boolean,
            selectedCategoryId: Long?,
            onToggle: (Long) -> Unit,
            onSelect: (Category) -> Unit
        ) {
            val context = itemView.context
            (itemView as? MaterialCardView)?.apply {
                setCardBackgroundColor(com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(context))
                setCardForegroundColor(ColorStateList.valueOf(Color.TRANSPARENT))
                foreground = null
            }
            val selectedChildCategory = children.firstOrNull { it.id == selectedCategoryId }
            parentName.text = parent.name
            parentIcon.setImageResource(resolveIcon(context, parent.icon))
            val rootSelected = children.isEmpty() && selectedCategoryId == parent.id
            header.isSelected = rootSelected
            expandIcon.setImageResource(when {
                rootSelected -> R.drawable.tabler_check
                expanded -> R.drawable.ic_expand_less
                else -> R.drawable.ic_expand_more
            })
            expandIcon.visibility = if (children.isEmpty() && !rootSelected) View.GONE else View.VISIBLE
            selectedChild.text = selectedChildCategory?.let { paths[it.id] }
            selectedChild.visibility = if (!expanded && selectedChildCategory != null) View.VISIBLE else View.GONE
            childrenContainer.visibility = if (expanded) View.VISIBLE else View.GONE
            header.contentDescription = when {
                children.isEmpty() -> context.getString(R.string.record_leaf_action, parent.name, 1)
                expanded -> context.getString(R.string.record_group_collapse, parent.name)
                selectedChildCategory != null -> context.getString(R.string.record_group_selection, parent.name, selectedChild.text)
                else -> context.getString(R.string.record_group_expand, parent.name)
            }
            header.setOnClickListener {
                if (children.isEmpty()) onSelect(parent) else onToggle(parent.id)
            }
            selectedChild.setOnClickListener { onToggle(parent.id) }
            childrenContainer.removeAllViews()
            if (!expanded) return

            val mixedDepth = children.any { it.parentId != parent.id }
            var row = createChildRow(context)
            children.forEachIndexed { index, child ->
                val newBranch = index == 0 || children[index - 1].parentId != child.parentId
                if (newBranch || row.childCount == CHILDREN_PER_ROW) {
                    if (index > 0) fillRow(row)
                    if (mixedDepth && newBranch) {
                        val label = LayoutInflater.from(context)
                            .inflate(R.layout.item_record_branch_path, childrenContainer, false) as TextView
                        label.text = context.getString(
                            R.string.record_branch_path, levels.getValue(child.id), child.parentId?.let(paths::get)
                        )
                        childrenContainer.addView(label)
                    }
                    if (index > 0) row = createChildRow(context)
                    childrenContainer.addView(row)
                }
                val childView = LayoutInflater.from(context)
                    .inflate(R.layout.item_category_child, row, false)
                childView.findViewById<ImageView>(R.id.image_drag_handle).visibility = View.GONE
                childView.findViewById<TextView>(R.id.text_child_name).text = child.name
                childView.findViewById<ImageView>(R.id.image_child_icon)
                    .setImageResource(resolveIcon(context, child.icon))
                val selected = child.id == selectedCategoryId
                childView.isSelected = selected
                childView.isFocusable = true
                childView.contentDescription = context.getString(R.string.record_leaf_action, paths[child.id], levels.getValue(child.id))
                childView.findViewById<View>(R.id.child_icon_container).backgroundTintList =
                    ColorStateList.valueOf(
                        ThemeColorHelper.resolveColor(
                            context,
                            if (selected) com.google.android.material.R.attr.colorPrimaryContainer
                            else com.google.android.material.R.attr.colorSurfaceContainerHigh
                        )
                    )
                childView.findViewById<ImageView>(R.id.image_child_icon).imageTintList =
                    ColorStateList.valueOf(
                        ThemeColorHelper.resolveColor(
                            context,
                        if (selected) com.google.android.material.R.attr.colorOnPrimaryContainer
                            else com.google.android.material.R.attr.colorOnSurfaceVariant
                        )
                    )
                childView.findViewById<TextView>(R.id.text_child_name).setTextColor(
                    ThemeColorHelper.resolveColor(
                        context,
                            if (selected) com.google.android.material.R.attr.colorOnPrimaryContainer
                        else com.google.android.material.R.attr.colorOnSurfaceVariant
                    )
                )
                childView.findViewById<ImageView>(R.id.image_child_selected).visibility =
                    if (selected) View.VISIBLE else View.GONE
                childView.setOnClickListener { onSelect(child) }
                row.addView(childView)
            }
            fillRow(row)
        }

        private fun fillRow(row: LinearLayout) {
            while (row.childCount < CHILDREN_PER_ROW) {
                row.addView(LayoutInflater.from(row.context).inflate(R.layout.item_category_child, row, false).apply {
                    visibility = View.INVISIBLE
                    isClickable = false
                })
            }
        }

        private fun createChildRow(context: android.content.Context) = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            gravity = Gravity.START
            orientation = LinearLayout.HORIZONTAL
        }

        private fun resolveIcon(context: android.content.Context, iconName: String?): Int =
            iconName?.let { TablerIconCatalog.resourceId(context, it) }
                ?.takeIf { it != 0 }
                ?: R.drawable.ic_category_other
    }

    private companion object {
        const val CHILDREN_PER_ROW = 4
    }
}
