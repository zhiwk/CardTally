package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.BottomNavigationOrderAdapter
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AiEntryPosition
import com.example.cardtally.util.AiEntryStyle
import com.example.cardtally.util.AssetDisplayHelper
import com.example.cardtally.util.BottomNavigationDestination
import com.example.cardtally.util.BottomNavigationOrder
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.view.AiNavigationButton
import com.example.cardtally.view.BottomNavigationShellRenderer
import com.example.cardtally.view.ElasticBottomNavigationView

class BottomNavigationSettingsFragment : Fragment() {
    private var orderAdapter: BottomNavigationOrderAdapter? = null
    private var previewShell: LinearLayout? = null
    private var previewDock: ElasticBottomNavigationView? = null
    private var previewAi: AiNavigationButton? = null
    private var previewStageWidth = 0
    private var previewSelectedId = R.id.nav_settings
    private var previewOrderOverride: List<BottomNavigationDestination>? = null
    private var renderingPreview = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_bottom_navigation_settings, container, false)
        previewSelectedId = savedInstanceState?.getInt(KEY_PREVIEW_SELECTED, R.id.nav_settings)
            ?: R.id.nav_settings
        com.example.cardtally.util.SettingsRowLayout.bindChoices(root,
            R.id.row_navigation_floating, R.id.row_navigation_docked,
            R.id.row_ai_entry_menu, R.id.row_ai_entry_circle,
            R.id.row_ai_entry_left, R.id.row_ai_entry_right)
        root.findViewById<TextView>(R.id.text_title).setText(R.string.settings_bottom_navigation)
        setupPreview(inflater, root)
        orderAdapter = BottomNavigationOrderAdapter { order ->
            BottomNavigationPreferences.saveVisibleMenuOrder(requireContext(), order)
            previewOrderOverride = null
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
            view?.let(::renderPreview)
        }.also { adapter ->
            adapter.onOrderPreview = { order ->
                previewOrderOverride = order
                renderPreview(root)
            }
            adapter.attach(root.findViewById(R.id.recycler_navigation_order))
        }
        root.findViewById<View>(R.id.button_reset_navigation_order).setOnClickListener {
            orderAdapter?.finishMove()
            BottomNavigationPreferences.resetMenuOrder(requireContext())
            bindSelection(root)
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
        }
        fun select(docked: Boolean) {
            BottomNavigationPreferences.saveDocked(requireContext(), docked)
            bindSelection(root)
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
        }
        fun selectAi(style: AiEntryStyle) {
            BottomNavigationPreferences.saveAiEntryStyle(requireContext(), style)
            bindSelection(root)
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
        }
        fun selectPosition(position: AiEntryPosition) {
            BottomNavigationPreferences.saveAiEntryPosition(requireContext(), position)
            bindSelection(root)
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
        }
        root.findViewById<View>(R.id.row_navigation_floating).setOnClickListener { select(false) }
        root.findViewById<View>(R.id.row_navigation_docked).setOnClickListener { select(true) }
        root.findViewById<View>(R.id.row_ai_entry_menu).setOnClickListener { selectAi(AiEntryStyle.IN_MENU) }
        root.findViewById<View>(R.id.row_ai_entry_circle).setOnClickListener { selectAi(AiEntryStyle.SEPARATE_CIRCLE) }
        root.findViewById<View>(R.id.row_ai_entry_left).setOnClickListener { selectPosition(AiEntryPosition.LEFT) }
        root.findViewById<View>(R.id.row_ai_entry_right).setOnClickListener { selectPosition(AiEntryPosition.RIGHT) }
        root.findViewById<View>(R.id.btn_back).setOnClickListener { parentFragmentManager.popBackStack() }
        bindSelection(root)
        return root
    }

    private fun setupPreview(inflater: LayoutInflater, root: View) {
        val stage = root.findViewById<FrameLayout>(R.id.navigation_preview_stage)
        val shell = inflater.inflate(R.layout.view_bottom_navigation_shell, stage, false) as LinearLayout
        val dock = shell.findViewById<ElasticBottomNavigationView>(R.id.bottom_navigation)
        val ai = shell.findViewById<AiNavigationButton>(R.id.ai_navigation_button)
        // Keep the real activity navigation IDs unique while reusing the exact shell layout.
        shell.id = R.id.navigation_preview_shell
        dock.id = R.id.navigation_preview_dock
        ai.id = R.id.navigation_preview_ai
        previewShell = shell
        previewDock = dock
        previewAi = ai
        stage.addView(shell)
        dock.setOnItemSelectedListener { item ->
            if (!renderingPreview) {
                previewSelectedId = item.itemId
                renderPreview()
            }
            true
        }
        dock.setOnItemReselectedListener { }
        ai.setOnClickListener {
            previewSelectedId = R.id.nav_agent
            renderPreview()
        }
        stage.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val width = right - left
            if (width != previewStageWidth || width != oldRight - oldLeft) {
                previewStageWidth = width
                renderPreview()
            }
        }
    }

    private fun renderPreview() {
        val root = view ?: return
        renderPreview(root)
    }

    private fun renderPreview(root: View) {
        val context = context ?: return
        val shell = previewShell ?: return
        val dock = previewDock ?: return
        val ai = previewAi ?: return
        val savedOrder = BottomNavigationPreferences.getMenuOrder(context)
        val fullOrder = previewOrderOverride?.let {
            BottomNavigationOrder.mergeVisible(savedOrder, it)
        } ?: savedOrder
        val docked = BottomNavigationPreferences.isDocked(context)
        val aiStyle = BottomNavigationPreferences.getAiEntryStyle(context)
        val aiPosition = BottomNavigationPreferences.getAiEntryPosition(context)
        val showAi = AiAssistantSettingsHelper.getAiAssistantEnabled(context)
        val showAssets = AssetDisplayHelper.getShowAsset(context)
        renderingPreview = true
        BottomNavigationShellRenderer.rebuildMenu(dock, fullOrder, previewSelectedId)
        val separateAi = BottomNavigationShellRenderer.applyVisibility(
            dock, ai, showAi, showAssets, aiStyle
        )
        if (!BottomNavigationShellRenderer.isDestinationVisible(dock, ai, previewSelectedId)) {
            previewSelectedId = BottomNavigationShellRenderer.firstVisibleDestination(dock)
        }
        BottomNavigationShellRenderer.applySelection(dock, ai, previewSelectedId)
        val stage = root.findViewById<View>(R.id.navigation_preview_stage)
        val availableWidth = shell.width.takeIf { it > 0 }
            ?: stage.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        BottomNavigationShellRenderer.applyAppearance(
            shell,
            ai,
            dock,
            docked,
            separateAi,
            aiPosition == AiEntryPosition.LEFT,
            availableWidth
        )
        renderingPreview = false
        updatePreviewStatus(root, dock, separateAi, aiPosition, showAi)
    }

    private fun updatePreviewStatus(
        root: View,
        dock: ElasticBottomNavigationView,
        separateAi: Boolean,
        aiPosition: AiEntryPosition,
        showAi: Boolean
    ) {
        val context = context ?: return
        val names = mutableListOf<String>()
        val menu = dock.menu
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.isVisible) names.add(item.title.toString())
        }
        if (separateAi) {
            val aiTitle = context.getString(R.string.nav_agent)
            if (aiPosition == AiEntryPosition.LEFT) names.add(0, aiTitle) else names.add(aiTitle)
        }
        val visible = getString(
            R.string.navigation_preview_visible_prefix,
            names.joinToString(getString(R.string.navigation_preview_separator))
        )
        val status = if (showAi) visible else visible + "\n" + getString(R.string.navigation_preview_ai_hidden_note)
        root.findViewById<TextView>(R.id.text_navigation_preview_status).text = status
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        view?.let(::bindSelection)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_PREVIEW_SELECTED, previewSelectedId)
        orderAdapter?.finishMove()
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        orderAdapter?.detach()
        view?.findViewById<RecyclerView>(R.id.recycler_navigation_order)?.adapter = null
        orderAdapter = null
        previewShell = null
        previewDock = null
        previewAi = null
        super.onDestroyView()
    }

    private fun bindSelection(root: View) {
        previewOrderOverride = null
        val docked = BottomNavigationPreferences.isDocked(requireContext())
        val separateAi = BottomNavigationPreferences.getAiEntryStyle(requireContext()) == AiEntryStyle.SEPARATE_CIRCLE
        val aiOnLeft = BottomNavigationPreferences.getAiEntryPosition(requireContext()) == AiEntryPosition.LEFT
        fun bind(row: Int, radio: Int, selected: Boolean) {
            root.findViewById<RadioButton>(radio).isChecked = selected
            root.findViewById<View>(row).isSelected = selected
        }
        bind(R.id.row_navigation_floating, R.id.radio_navigation_floating, !docked)
        bind(R.id.row_navigation_docked, R.id.radio_navigation_docked, docked)
        bind(R.id.row_ai_entry_menu, R.id.radio_ai_entry_menu, !separateAi)
        bind(R.id.row_ai_entry_circle, R.id.radio_ai_entry_circle, separateAi)
        bind(R.id.row_ai_entry_left, R.id.radio_ai_entry_left, aiOnLeft)
        bind(R.id.row_ai_entry_right, R.id.radio_ai_entry_right, !aiOnLeft)
        root.findViewById<View>(R.id.section_ai_entry_position).visibility = if (separateAi) View.VISIBLE else View.GONE
        orderAdapter?.finishMove()
        orderAdapter?.submitOrder(BottomNavigationPreferences.getVisibleMenuOrder(requireContext()))
        renderPreview(root)
    }

    private companion object {
        const val KEY_PREVIEW_SELECTED = "navigation_preview_selected"
    }
}
