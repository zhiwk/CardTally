package com.example.cardtally.view

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.example.cardtally.R
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.BottomNavigationDestination
import com.example.cardtally.util.ThemeColorHelper
import kotlin.math.max
import kotlin.math.min

/** Shared rendering rules for the real bottom navigation shell and its settings preview. */
internal object BottomNavigationShellRenderer {
    const val FLOATING_SIDE_DP = 16
    const val FLOATING_TOP_DP = 8
    const val FLOATING_BOTTOM_DP = 8
    const val DOCKED_VERTICAL_DP = 2
    const val AI_GAP_DP = 8
    const val DOCKED_AI_OUTER_DP = 8
    const val IDEAL_ITEM_WIDTH_DP = 80
    const val IDEAL_EXTRA_WIDTH_DP = 8
    const val DOCK_MIN_HEIGHT_DP = 60
    const val DOCK_ELEVATION_DP = 3

    fun rebuildMenu(
        dock: ElasticBottomNavigationView,
        order: List<BottomNavigationDestination>,
        selectedId: Int? = null
    ) {
        val menu = dock.menu
        if ((0 until menu.size()).map { menu.getItem(it).itemId } == order.map { it.menuId }) return
        menu.clear()
        order.forEachIndexed { index, destination ->
            menu.add(0, destination.menuId, index, destination.titleRes).apply {
                setIcon(destination.iconRes)
                isCheckable = true
            }
        }
        selectedId?.let { menu.findItem(it)?.isChecked = true }
    }

    fun applyVisibility(
        dock: ElasticBottomNavigationView,
        ai: AiNavigationButton,
        showAi: Boolean,
        showAssets: Boolean,
        aiStyle: AiEntryStyle
    ): Boolean {
        val separateAi = showAi && aiStyle == AiEntryStyle.SEPARATE_CIRCLE
        val menu = dock.menu
        menu.findItem(R.id.nav_agent)?.isVisible = showAi && !separateAi
        menu.findItem(R.id.nav_asset)?.isVisible = showAssets
        ai.visibility = if (separateAi) View.VISIBLE else View.GONE
        return separateAi
    }

    fun applySelection(
        dock: ElasticBottomNavigationView,
        ai: AiNavigationButton,
        selectedId: Int
    ) {
        val menu = dock.menu
        val targetId = if (menu.findItem(selectedId) != null) selectedId else firstVisibleDestination(dock)
        val target = menu.findItem(targetId) ?: return
        // NavigationBarMenu marks every destination exclusive-checkable. Calling setChecked(false)
        // on an unchecked MenuItemImpl still selects that item (setExclusiveItemChecked ignores
        // the boolean), so only check the intended target once and let MenuBuilder clear siblings.
        target.isChecked = true
        val externalSelected = ai.visibility == View.VISIBLE && targetId == R.id.nav_agent
        ai.isSelected = externalSelected
        dock.setExternalDestinationSelected(externalSelected)
    }

    fun firstVisibleDestination(dock: ElasticBottomNavigationView): Int {
        val menu = dock.menu
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.isVisible) return item.itemId
        }
        return R.id.nav_settings
    }

    fun isDestinationVisible(
        dock: ElasticBottomNavigationView,
        ai: AiNavigationButton,
        destinationId: Int
    ): Boolean = when {
        destinationId == R.id.nav_agent -> ai.visibility == View.VISIBLE ||
            dock.menu.findItem(R.id.nav_agent)?.isVisible == true
        else -> dock.menu.findItem(destinationId)?.isVisible == true
    }

    private fun resolveRowHeight(
        ai: AiNavigationButton,
        dock: ElasticBottomNavigationView,
        separateAi: Boolean
    ): Int {
        val context = dock.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val iconContainer = dock.findViewById<View>(
            com.google.android.material.R.id.navigation_bar_item_icon_container
        )
        val iconHeight = if (iconContainer != null) {
            iconContainer.measure(unspecified, unspecified)
            iconContainer.measuredHeight
        } else {
            dock.itemIconSize
        }
        val labelGroup = dock.findViewById<View>(
            com.google.android.material.R.id.navigation_bar_item_labels_group
        )
        val labelHeight = if (labelGroup != null) {
            labelGroup.measure(unspecified, unspecified)
            labelGroup.measuredHeight
        } else {
            val textPx = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP,
                12f,
                context.resources.displayMetrics
            )
            (textPx * 1.35f + 0.5f).toInt()
        }
        val dockContent = iconHeight + dp(2) + labelHeight +
            dock.paddingTop + dock.paddingBottom
        val aiSide = if (separateAi) ai.resolveIntrinsicSide() else 0
        return maxOf(dp(DOCK_MIN_HEIGHT_DP), dockContent, aiSide)
    }

    fun applyAppearance(
        shell: LinearLayout,
        ai: AiNavigationButton,
        dock: ElasticBottomNavigationView,
        docked: Boolean,
        separateAi: Boolean,
        aiOnLeft: Boolean,
        availableWidth: Int
    ) {
        val context = shell.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val rowHeight = resolveRowHeight(ai, dock, separateAi)

        val aiIndex = if (aiOnLeft) 0 else shell.childCount - 1
        if (shell.indexOfChild(ai) != aiIndex) {
            // Move the existing destination view, keeping selection and accessibility semantics.
            shell.removeView(ai)
            shell.addView(ai, aiIndex)
        }

        val side = if (docked) 0 else dp(FLOATING_SIDE_DP)
        val top = if (docked) dp(DOCKED_VERTICAL_DP) else dp(FLOATING_TOP_DP)
        val bottom = if (docked) dp(DOCKED_VERTICAL_DP) else dp(FLOATING_BOTTOM_DP)
        if (shell.paddingStart != side || shell.paddingEnd != side ||
            shell.paddingTop != top || shell.paddingBottom != bottom) {
            shell.setPaddingRelative(side, top, side, bottom)
        }
        shell.gravity = Gravity.CENTER
        shell.elevation = 0f
        shell.background = if (docked) {
            GradientDrawable().apply {
                setColor(ThemeColorHelper.resolveCardSurface(context) or 0xFF000000.toInt())
                val radius = 12 * density
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        } else null

        val gap = dp(AI_GAP_DP)
        val edge = if (docked) dp(DOCKED_AI_OUTER_DP) else 0
        val aiParams = ai.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(rowHeight, rowHeight)
        val marginStart = if (aiOnLeft) edge else gap
        val marginEnd = if (aiOnLeft) gap else edge
        var aiParamsChanged = false
        if (aiParams.marginStart != marginStart || aiParams.marginEnd != marginEnd ||
            aiParams.topMargin != 0 || aiParams.bottomMargin != 0) {
            aiParams.marginStart = marginStart
            aiParams.marginEnd = marginEnd
            aiParams.topMargin = 0
            aiParams.bottomMargin = 0
            aiParamsChanged = true
        }
        if (aiParams.width != rowHeight || aiParams.height != rowHeight) {
            aiParams.width = rowHeight
            aiParams.height = rowHeight
            aiParamsChanged = true
        }
        if (aiParamsChanged) ai.layoutParams = aiParams
        ai.setDockedAppearance(docked)
        dock.setDocked(docked)

        val visibleCount = (0 until dock.menu.size()).count { dock.menu.getItem(it).isVisible }
        val dockParams = dock.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        if (docked) {
            if (dockParams.width != 0 || dockParams.weight != 1f || dockParams.height != rowHeight) {
                dockParams.width = 0
                dockParams.height = rowHeight
                dockParams.weight = 1f
                dock.layoutParams = dockParams
            }
        } else {
            val width = if (availableWidth > 0) {
                val inner = (availableWidth - side * 2).coerceAtLeast(0)
                val aiSpace = if (separateAi) rowHeight + gap else 0
                val dockAvailable = (inner - aiSpace).coerceAtLeast(0)
                val ideal = dp(IDEAL_ITEM_WIDTH_DP) * visibleCount + dp(IDEAL_EXTRA_WIDTH_DP)
                min(dockAvailable, ideal)
            } else {
                LinearLayout.LayoutParams.WRAP_CONTENT
            }
            if (dockParams.width != width || dockParams.weight != 0f || dockParams.height != rowHeight) {
                dockParams.width = width
                dockParams.height = rowHeight
                dockParams.weight = 0f
                dock.layoutParams = dockParams
            }
        }
    }
}
