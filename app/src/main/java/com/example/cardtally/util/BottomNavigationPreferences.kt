package com.example.cardtally.util

import android.content.Context

object BottomNavigationPreferences {
    private const val NAME = "bottom_navigation_prefs"
    private const val COMPAT_NAME = "navigation_compat_prefs"
    private const val KEY_AI_STYLE_RESOLVED = "ai_entry_style_resolved"

    fun getMenuOrder(context: Context): List<BottomNavigationDestination> = BottomNavigationOrder.decode(
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).all["item_order"]
    )
    fun getVisibleMenuOrder(context: Context): List<BottomNavigationDestination> = getMenuOrder(context).filter {
        when (it) {
            BottomNavigationDestination.ASSETS -> AssetDisplayHelper.getShowAsset(context)
            BottomNavigationDestination.AGENT -> AiAssistantSettingsHelper.getAiAssistantEnabled(context) &&
                getAiEntryStyle(context) == AiEntryStyle.IN_MENU
            else -> true
        }
    }
    fun saveMenuOrder(context: Context, order: List<BottomNavigationDestination>) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("item_order", BottomNavigationOrder.encode(order)).apply()
    }
    fun saveVisibleMenuOrder(context: Context, order: List<BottomNavigationDestination>) {
        saveMenuOrder(context, BottomNavigationOrder.mergeVisible(getMenuOrder(context), order))
    }
    fun resetMenuOrder(context: Context) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit().remove("item_order").apply()
    }

    fun getAiEntryStyle(context: Context): AiEntryStyle {
        val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        AiEntryStyle.fromPreferenceOrNull(prefs.all["ai_entry_style"])?.let { return it }
        val compat = context.getSharedPreferences(COMPAT_NAME, Context.MODE_PRIVATE)
        if (compat.getBoolean(KEY_AI_STYLE_RESOLVED, false)) return AiEntryStyle.IN_MENU
        val hasNavigationPreferences = prefs.contains("style") ||
            prefs.contains("item_order") || prefs.contains("ai_entry_position")
        val resolved = AiEntryStyle.defaultForMissingPreference(
            hasNavigationPreferences,
            isUpdatedInstall(context)
        )
        prefs.edit().putString("ai_entry_style", resolved.preferenceValue).apply()
        compat.edit().putBoolean(KEY_AI_STYLE_RESOLVED, true).apply()
        return resolved
    }

    fun saveAiEntryStyle(context: Context, style: AiEntryStyle) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("ai_entry_style", style.preferenceValue).apply()
        context.getSharedPreferences(COMPAT_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AI_STYLE_RESOLVED, true).apply()
    }

    fun getAiEntryPosition(context: Context): AiEntryPosition = AiEntryPosition.fromPreference(
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).all["ai_entry_position"]
    )
    fun saveAiEntryPosition(context: Context, position: AiEntryPosition) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("ai_entry_position", position.preferenceValue).apply()
    }
    fun isDocked(context: Context): Boolean =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).all["style"] == "docked"
    fun saveDocked(context: Context, docked: Boolean) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
            .putString("style", if (docked) "docked" else "floating").apply()
    }

    @Suppress("DEPRECATION")
    private fun isUpdatedInstall(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        // Allow for millisecond jitter on a fresh install; real upgrades are well beyond this.
        info.lastUpdateTime - info.firstInstallTime > 60_000L
    }.getOrDefault(false)
}
