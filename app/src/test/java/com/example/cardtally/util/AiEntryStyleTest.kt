package com.example.cardtally.util

import org.junit.Assert.assertEquals
import org.junit.Test

class AiEntryStyleTest {
    @Test
    fun missingOrUnknownPreferencesUseTheNewInMenuDefault() {
        listOf(null, "", "unknown", true, 1).forEach { value ->
            assertEquals(AiEntryStyle.IN_MENU, AiEntryStyle.fromPreference(value))
        }
    }

    @Test
    fun savedStylesRoundTripWithoutChangingTheirMeaning() {
        AiEntryStyle.entries.forEach { style ->
            assertEquals(style, AiEntryStyle.fromPreference(style.preferenceValue))
        }
        assertEquals(AiEntryStyle.IN_MENU, AiEntryStyle.fromPreference("menu"))
        assertEquals(AiEntryStyle.SEPARATE_CIRCLE, AiEntryStyle.fromPreference("circle"))
    }

    @Test
    fun legacyInstallationsWithoutSavedStyleKeepTheSeparateCircleDefault() {
        listOf("floating", "docked").forEach { value ->
            assertEquals(AiEntryStyle.IN_MENU, AiEntryStyle.fromPreference(value))
        }
        assertEquals(AiEntryStyle.SEPARATE_CIRCLE,
            AiEntryStyle.defaultForMissingPreference(hasNavigationPreferences = true, updatedInstall = false))
        assertEquals(AiEntryStyle.SEPARATE_CIRCLE,
            AiEntryStyle.defaultForMissingPreference(hasNavigationPreferences = false, updatedInstall = true))
        assertEquals(AiEntryStyle.IN_MENU,
            AiEntryStyle.defaultForMissingPreference(hasNavigationPreferences = false, updatedInstall = false))
    }
}
