package com.example.cardtally.util

enum class AiEntryStyle(val preferenceValue: String) {
    IN_MENU("menu"),
    SEPARATE_CIRCLE("circle");

    companion object {
        fun fromPreferenceOrNull(value: Any?): AiEntryStyle? =
            entries.firstOrNull { it.preferenceValue == value }

        fun fromPreference(value: Any?): AiEntryStyle =
            fromPreferenceOrNull(value) ?: IN_MENU

        /**
         * New installations prefer the in-menu AI entry. Existing installations that never
         * persisted ai_entry_style keep the legacy separate-circle default.
         */
        fun defaultForMissingPreference(
            hasNavigationPreferences: Boolean,
            updatedInstall: Boolean
        ): AiEntryStyle = if (hasNavigationPreferences || updatedInstall) SEPARATE_CIRCLE else IN_MENU
    }
}
