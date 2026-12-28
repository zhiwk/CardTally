package com.example.cardtally.util

/** Shared by typed archives and untyped legacy JSON, including on a fresh installation. */
internal fun expectedPreferenceType(name: String, key: String): String? = when (name) {
    "ai_assistant_settings_prefs" -> when (key) {
        "ai_assistant_enabled", "explicit_api_config", "record_tools_enabled",
        "new_session_on_entry", "auto_archive_enabled", "text_directory_sharing" -> "boolean"
        "active_session_id" -> "long"
        // compression_target_tokens is a legacy editable setting kept restorable but ignored.
        "context_window_tokens", "compression_trigger_percent", "compression_target_tokens",
        "auto_archive_days", "ai_connect_timeout_seconds", "ai_read_timeout_seconds",
        "ai_write_timeout_seconds", "ai_call_timeout_seconds" -> "int"
        "ai_api_key", "minimax_model", "minimax_base_url", "thinking_effort",
        "assistant_prompt" -> "string"
        else -> null
    }
    "quick_add_prefs" -> when (key) {
        "quick_add_enabled" -> "boolean"
        "startup_destination" -> "string"
        else -> null
    }
    "asset_display_prefs" -> if (key == "show_asset_enabled" || key.startsWith("asset_section_expanded_")) "boolean" else null
    "scroll_top_fab_prefs" -> if (key == "scroll_top_fab_enabled") "boolean" else null
    "category_hierarchy_settings_prefs" -> if (key == "category_hierarchy_max_depth") "int" else null
    "record_photo_settings" -> if (key == "max_photos_per_record") "int" else null
    "cardtally_preferences" -> if (key in setOf("income_expense_color_mode", "week_start_day")) "int" else null
    "theme_prefs" -> if (key in setOf("theme_mode", "card_opacity", "wallpaper_palette", "launcher_icon_mode")) "int" else null
    "ledger_ux_prefs" -> when (key) {
        "ledger_ux_schema_version" -> "int"
        "ledger_startup_behavior", "ledger_last_view" -> "string"
        else -> null
    }
    "ledger_session" -> if (key == "current_ledger_id") "long" else null
    "default_record_asset_prefs" -> if (key.endsWith("_asset_id")) "long" else null
    "record_category_order_prefs" -> "string"
    "record_entry_mode_prefs" -> if (key == "record_entry_mode") "string" else null
    "bottom_navigation_prefs" -> if (key in setOf("style", "ai_entry_style", "ai_entry_position", "item_order")) "string" else null
    "statistics_ranking_mode_prefs" -> if (key == "statistics_ranking_mode") "string" else null
    "language_prefs" -> when (key) {
        "app_language" -> "string"
        "pending_locale_transition" -> "boolean"
        else -> null
    }
    "cloud_internal" -> when (key) {
        "device", "status" -> "string"
        "status_time" -> "long"
        else -> null
    }
    "launch_analytics" -> when (key) {
        "enabled" -> "boolean"
        "installation_id" -> "string"
        else -> null
    }
    else -> null
}

internal fun isNonRestorablePreferenceKey(name: String, key: String): Boolean =
    name == "ai_assistant_settings_prefs" &&
        key in setOf("text_directory_consent_state", "text_directory_consent_scope")
