package com.example.cardtally.util

import android.content.Context

object AssetDisplayHelper {
    private const val PREFS_NAME = "asset_display_prefs"
    private const val KEY_SHOW_ASSET = "show_asset_enabled"

    fun saveShowAsset(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SHOW_ASSET, enabled).apply()
    }

    fun getShowAsset(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SHOW_ASSET, false)
    }

    fun isSectionExpanded(context: Context, section: String): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("asset_section_expanded_$section", true)

    fun setSectionExpanded(context: Context, section: String, expanded: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("asset_section_expanded_$section", expanded).apply()
    }
}
