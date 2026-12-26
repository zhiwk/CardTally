package com.example.cardtally.util

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import com.example.cardtally.R
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.network.MiniMaxConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Shared consent dialog for sharing the current ledger's account/category directory.
 *
 * Keeps the ordinary AppDialogs confirmation look (short title/message/actions) while
 * placing the full address/model, concrete directory preview and mandatory disclosures
 * behind an in-dialog expandable section.
 */
internal object AiDirectoryShareConsentDialog {
    private data class Scope(
        val ledgerName: String,
        val accounts: List<Asset>,
        val expensePaths: List<String>,
        val incomePaths: List<String>
    ) {
        val categoryCount: Int get() = expensePaths.size + incomePaths.size
    }

    fun create(
        context: Context,
        config: MiniMaxConfig,
        ledgerId: Long,
        onAllow: () -> Unit,
        onDecline: () -> Unit
    ): AlertDialog {
        val scope = loadScope(context, ledgerId)
        val destination = destinationLabel(config)
            ?: context.getString(R.string.ai_preview_destination_unknown)
        val model = config.model.trim().ifBlank {
            context.getString(R.string.ai_directory_share_consent_none)
        }
        val message = context.getString(
            R.string.ai_directory_share_consent_body,
            destination,
            model
        )
        val content = buildExpandableContent(context, buildDetails(context, config, scope))
        var resolved = false
        val dialog = AppDialogs.alertBuilder(context)
            .setTitle(R.string.ai_directory_share_consent_title)
            .setMessage(message)
            .setView(content)
            .setPositiveButton(R.string.ai_directory_share_allow) { _, _ ->
                if (resolved) return@setPositiveButton
                resolved = true
                onAllow()
            }
            .setNegativeButton(R.string.ai_directory_share_no) { _, _ ->
                if (resolved) return@setNegativeButton
                resolved = true
                onDecline()
            }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        return dialog
    }

    private fun loadScope(context: Context, ledgerId: Long): Scope =
        DatabaseHelper(context, ledgerId).use { db ->
            val ledgerName = db.getLedgers().firstOrNull { it.id == ledgerId }?.name.orEmpty()
            val accounts = db.getLedgerAvailableAssets(ledgerId)
            val leaves = (db.getLeafCategoriesByType(0) + db.getLeafCategoriesByType(1))
                .distinctBy { it.id }
            val allCategories = db.getCategoriesByType(0) + db.getCategoriesByType(1)
            val paths = RecordCategoryDisplay.paths(allCategories)
            val expensePaths = leaves.filter { it.type == 0 }
                .map { paths[it.id] ?: it.name }.distinct()
            val incomePaths = leaves.filter { it.type == 1 }
                .map { paths[it.id] ?: it.name }.distinct()
            Scope(ledgerName, accounts, expensePaths, incomePaths)
        }

    private fun buildDetails(context: Context, config: MiniMaxConfig, scope: Scope): String {
        val missing = context.getString(R.string.ai_directory_share_consent_none)
        val address = fullAddress(config) ?: context.getString(R.string.ai_preview_destination_unknown)
        val model = config.model.trim().ifBlank { missing }
        val ledgerName = scope.ledgerName.ifBlank { missing }
        val hidden = context.getString(R.string.ai_directory_share_consent_card_hidden)
        val accountText = if (scope.accounts.isEmpty()) missing else scope.accounts.joinToString("\n") {
            context.getString(
                R.string.ai_directory_share_consent_account_item,
                maskCardNumbers(it.name, hidden),
                assetTypeLabel(context, it.type)
            )
        }
        val separator = context.getString(R.string.ai_card_list_separator)
        val categoryLines = buildList {
            if (scope.expensePaths.isNotEmpty()) {
                add(
                    context.getString(
                        R.string.ai_directory_share_consent_category_group,
                        context.getString(R.string.record_type_expense),
                        scope.expensePaths.joinToString(separator)
                    )
                )
            }
            if (scope.incomePaths.isNotEmpty()) {
                add(
                    context.getString(
                        R.string.ai_directory_share_consent_category_group,
                        context.getString(R.string.record_type_income),
                        scope.incomePaths.joinToString(separator)
                    )
                )
            }
        }
        val categoryText = categoryLines.joinToString("\n").ifBlank { missing }
        return listOf(
            context.getString(R.string.ai_directory_share_consent_address, address),
            context.getString(R.string.ai_directory_share_consent_model, model),
            context.getString(
                R.string.ai_directory_share_consent_ledger,
                ledgerName,
                scope.accounts.size,
                scope.categoryCount
            ),
            context.getString(R.string.ai_directory_share_consent_accounts, accountText),
            context.getString(R.string.ai_directory_share_consent_categories, categoryText),
            context.getString(R.string.ai_directory_share_consent_details)
        ).joinToString("\n\n")
    }

    private fun buildExpandableContent(context: Context, details: String): View {
        fun dp(value: Int) = (context.resources.displayMetrics.density * value).toInt()
        val accent = ThemeColorHelper.resolveColor(context, com.google.android.material.R.attr.colorPrimary)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
        }
        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            background = attrs.getDrawable(0)
            attrs.recycle()
        }
        val toggleLabel = TextView(context).apply {
            text = context.getString(R.string.ai_directory_share_consent_toggle)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(accent)
        }
        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.tabler_chevron_right)
            imageTintList = ColorStateList.valueOf(accent)
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        toggleRow.addView(
            toggleLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        toggleRow.addView(
            chevron,
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(4) }
        )
        val detailsView = TextView(context).apply {
            text = details
            textSize = 14f
            setTextColor(
                ThemeColorHelper.resolveColor(
                    context, com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
            setLineSpacing(dp(3).toFloat(), 1f)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(4))
        }
        var expanded = false
        fun applyExpanded() {
            detailsView.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.setImageResource(
                if (expanded) R.drawable.tabler_chevron_down else R.drawable.tabler_chevron_right
            )
            toggleLabel.text = context.getString(
                if (expanded) R.string.ai_directory_share_consent_toggle_collapse
                else R.string.ai_directory_share_consent_toggle
            )
            toggleRow.contentDescription = toggleLabel.text
            ViewCompat.setStateDescription(
                toggleRow,
                context.getString(
                    if (expanded) R.string.ai_disclosure_expanded
                    else R.string.ai_disclosure_collapsed
                )
            )
        }
        applyExpanded()
        toggleRow.setOnClickListener {
            expanded = !expanded
            applyExpanded()
        }
        root.addView(toggleRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(detailsView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return root
    }

    private fun assetTypeLabel(context: Context, type: Int): String = context.getString(
        when (type) {
            0 -> R.string.asset_type_cash
            1 -> R.string.asset_type_bank
            2 -> R.string.asset_type_alipay
            3 -> R.string.asset_type_wechat
            else -> R.string.record_asset_none
        }
    )

    /** Short real origin; never includes path, query, credentials or the API key. */
    internal fun destinationLabel(config: MiniMaxConfig): String? {
        val url = config.requestUrl.trim().toHttpUrlOrNull() ?: return null
        val host = url.host.takeIf { it.isNotBlank() } ?: return null
        val standardPort = (url.scheme == "https" && url.port == 443) ||
            (url.scheme == "http" && url.port == 80)
        return "${url.scheme}://$host" + if (standardPort) "" else ":${url.port}"
    }

    /**
     * Full endpoint path for the expanded section. Credentials and query parameters are
     * deliberately omitted because a configured URL may contain secret tokens.
     */
    internal fun fullAddress(config: MiniMaxConfig): String? {
        val url = config.requestUrl.trim().toHttpUrlOrNull() ?: return null
        val host = url.host.takeIf { it.isNotBlank() } ?: return null
        val standardPort = (url.scheme == "https" && url.port == 443) ||
            (url.scheme == "http" && url.port == 80)
        val port = if (standardPort) "" else ":${url.port}"
        val path = url.encodedPath.takeIf { it.isNotBlank() } ?: "/"
        return "${url.scheme}://$host$port$path"
    }

    internal fun maskCardNumbers(value: String, replacement: String): String =
        Regex("""(?<!\d)(?:\d[ -]?){6,19}(?!\d)""").replace(value) { replacement }
}
