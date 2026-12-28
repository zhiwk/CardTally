package com.example.cardtally

import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.ThemeHelper
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityThemeApplicationTest {
    @Before
    fun setUp() {
        ThemeHelper.saveTheme(InstrumentationRegistry.getInstrumentation().targetContext, ThemeHelper.THEME_LIGHT)
        ThemeHelper.saveWallpaperPalette(InstrumentationRegistry.getInstrumentation().targetContext, ThemeHelper.THEME_DARK)
        ThemeHelper.saveCardOpacity(InstrumentationRegistry.getInstrumentation().targetContext, 80)
    }

    @After
    fun restoreLightPreference() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ThemeHelper.saveTheme(instrumentation.targetContext, ThemeHelper.THEME_LIGHT)
        ThemeHelper.saveWallpaperPalette(instrumentation.targetContext, ThemeHelper.THEME_DARK)
        ThemeHelper.saveCardOpacity(instrumentation.targetContext, 80)
        instrumentation.runOnMainSync { ThemeHelper.applyThemeMode(ThemeHelper.THEME_LIGHT) }
    }

    @Test
    fun savedDarkPreference_recolorsPagesAndPreservesCurrentDestination() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var lightBackground = 0
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                lightBackground = activity.getColor(R.color.background_light)
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_settings
            }
            instrumentation.waitForIdleSync()
            ThemeHelper.saveTheme(instrumentation.targetContext, ThemeHelper.THEME_DARK)
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(Configuration.UI_MODE_NIGHT_YES,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                val darkBackground = activity.getColor(R.color.background_light)
                assertNotEquals(lightBackground, darkBackground)
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, fragment is SettingsFragment)
                assertEquals(darkBackground, (fragment?.view?.background as ColorDrawable).color)
                val ledgerEntry = fragment!!.requireView().findViewById<ViewGroup>(R.id.card_ledger_management)
                assertEquals(
                    1,
                    ledgerEntry.descendants.filterIsInstance<TextView>()
                        .count { it.text.toString() == activity.getString(R.string.ledger_direct_title) }
                )
                assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
            }
            scenario.onActivity { activity ->
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView().findViewById<View>(R.id.card_theme).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, appearance is AppearanceSettingsFragment)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(true, appearance!!.requireView().findViewById<RadioButton>(R.id.radio_theme_dark).isChecked)
                listOf(R.id.radio_theme_light, R.id.radio_theme_dark, R.id.radio_theme_system,
                    R.id.radio_wallpaper_light, R.id.radio_wallpaper_dark, R.id.radio_wallpaper_system).forEach { id ->
                    val option = appearance.requireView().findViewById<RadioButton>(id)
                    assertEquals("appearance options must not retain a start-side radio", null, option.buttonDrawable)
                    assertEquals("appearance options need an end-side indicator", true,
                        option.compoundDrawablesRelative[2] != null)
                    assertEquals("whole appearance option must remain clickable", true, option.isClickable)
                }
                appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_dark).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, appearance is AppearanceSettingsFragment)
                assertEquals(ThemeHelper.THEME_WALLPAPER, ThemeHelper.getTheme(activity))
                assertEquals(Configuration.UI_MODE_NIGHT_YES,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.wallpaper_background).visibility)
                assertEquals(android.graphics.Color.TRANSPARENT, (appearance!!.requireView().background as ColorDrawable).color)
                assertEquals(true, appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_dark).isChecked)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                appearance.requireView().findViewById<com.google.android.material.slider.Slider>(R.id.slider_card_opacity).value = 30f
                appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_light).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                assertEquals(ThemeHelper.THEME_WALLPAPER, ThemeHelper.getTheme(activity))
                assertEquals(ThemeHelper.THEME_LIGHT, ThemeHelper.getWallpaperPalette(activity))
                assertEquals(Configuration.UI_MODE_NIGHT_NO,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.wallpaper_background).visibility)
                assertEquals(android.graphics.Color.WHITE,
                    com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(activity) or 0xFF000000.toInt())
                assertEquals(-1, appearance.requireView().findViewById<android.widget.RadioGroup>(R.id.group_theme).checkedRadioButtonId)
                assertEquals(true, appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_light).isChecked)
                assertEquals(30, ThemeHelper.getCardOpacity(activity))
                assertEquals(77, android.graphics.Color.alpha(com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(activity)))
                appearance.requireView().findViewById<com.google.android.material.slider.Slider>(R.id.slider_card_opacity).value = 55f
                appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_dark).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertEquals(Configuration.UI_MODE_NIGHT_YES,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(activity.getColor(R.color.surface_light),
                    com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(activity) or 0xFF000000.toInt())
                assertEquals(55, ThemeHelper.getCardOpacity(activity))
                assertEquals(140, android.graphics.Color.alpha(com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(activity)))
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                    .requireView().findViewById<RadioButton>(R.id.radio_wallpaper_system).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
                assertEquals(ThemeHelper.THEME_WALLPAPER, ThemeHelper.getTheme(activity))
                assertEquals(ThemeHelper.THEME_SYSTEM, ThemeHelper.getWallpaperPalette(activity))
                assertEquals(android.content.res.Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(55, ThemeHelper.getCardOpacity(activity))
                assertEquals(140, android.graphics.Color.alpha(com.example.cardtally.util.ThemeColorHelper.resolveCardSurface(activity)))
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.wallpaper_background).visibility)
                assertEquals(true, appearance.requireView().findViewById<RadioButton>(R.id.radio_wallpaper_system).isChecked)
                appearance.requireView().findViewById<RadioButton>(R.id.radio_theme_dark).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, appearance is AppearanceSettingsFragment)
                assertEquals(ThemeHelper.THEME_DARK, ThemeHelper.getTheme(activity))
                assertEquals(View.GONE, activity.findViewById<View>(R.id.wallpaper_background).visibility)
                assertEquals(activity.getColor(R.color.background_light), (appearance!!.requireView().background as ColorDrawable).color)
                appearance.requireView().findViewById<RadioButton>(R.id.radio_theme_light).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, appearance is AppearanceSettingsFragment)
                assertEquals(ThemeHelper.THEME_LIGHT, ThemeHelper.getTheme(activity))
                assertEquals(Configuration.UI_MODE_NIGHT_NO,
                    activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(true, appearance!!.requireView().findViewById<RadioButton>(R.id.radio_theme_light).isChecked)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                appearance.requireView().findViewById<RadioButton>(R.id.radio_theme_system).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.recreate()
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val appearance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, appearance is AppearanceSettingsFragment)
                assertEquals(ThemeHelper.THEME_SYSTEM, ThemeHelper.getTheme(activity))
                assertEquals(true, appearance!!.requireView().findViewById<RadioButton>(R.id.radio_theme_system).isChecked)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_shell).visibility)
                appearance.requireView().findViewById<View>(R.id.btn_back).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val settings = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(true, settings is SettingsFragment)
                assertEquals(activity.getString(R.string.theme_system), settings!!.requireView()
                    .findViewById<TextView>(R.id.text_current_theme).text.toString())
                val settingsRoot = settings.requireView()
                val valueRows = mapOf(
                    R.id.card_theme to R.id.text_current_theme,
                    R.id.card_bottom_navigation to R.id.text_bottom_navigation_style,
                    R.id.card_language to R.id.text_current_language,
                    R.id.card_income_expense_color to R.id.text_income_expense_color,
                    R.id.card_week_start to R.id.text_week_start,
                    R.id.card_record_entry_mode to R.id.text_record_entry_mode,
                    R.id.card_startup_destination to R.id.text_startup_destination,
                    R.id.card_default_expense_asset to R.id.text_default_expense_asset,
                    R.id.card_default_income_asset to R.id.text_default_income_asset,
                    R.id.card_record_photo_limit to R.id.text_record_photo_limit
                )
                valueRows.forEach { (rowId, valueId) ->
                    val row = settingsRoot.findViewById<android.widget.LinearLayout>(rowId)
                    val value = settingsRoot.findViewById<TextView>(valueId)
                    assertEquals("Option result must stay in the trailing row column", row, value.parent)
                    assertEquals(1, value.maxLines)
                    assertEquals(android.text.TextUtils.TruncateAt.END, value.ellipsize)
                    assertEquals(true, value.maxWidth <= row.width / 2)
                }
                val expectedGroups = listOf(
                    R.id.group_ledger_categories to listOf(
                        R.id.card_category, R.id.card_ledger_management, R.id.card_show_asset
                    ),
                    R.id.group_record_preferences to listOf(
                        R.id.card_record_entry_mode, R.id.card_default_expense_asset,
                        R.id.card_default_income_asset, R.id.card_recurring_records,
                        R.id.card_record_photo_limit, R.id.card_week_start
                    ),
                    R.id.group_display_startup to listOf(
                        R.id.card_theme, R.id.card_income_expense_color, R.id.card_language,
                        R.id.card_bottom_navigation, R.id.card_startup_destination
                    ),
                    R.id.group_ai_settings to listOf(R.id.card_ai_assistant),
                    R.id.group_backup to listOf(
                        R.id.card_export_data, R.id.card_import_data, R.id.card_cloud_backup
                    ),
                    R.id.group_app_behavior to listOf(R.id.card_scroll_top_fab, R.id.card_launch_analytics),
                    R.id.group_about to listOf(R.id.card_about)
                )
                expectedGroups.forEach { (groupId, rowIds) ->
                    val group = settingsRoot.findViewById<android.widget.LinearLayout>(groupId)
                    assertEquals(rowIds, (0 until group.childCount).map { group.getChildAt(it).id })
                }
                val photoRow = settingsRoot.findViewById<android.widget.LinearLayout>(R.id.card_record_photo_limit)
                assertEquals("Title and real description must remain together", 2,
                    (photoRow.getChildAt(0) as android.widget.LinearLayout).childCount)
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.nav_shell).visibility)
                assertEquals(R.id.nav_settings, activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId)
                val colorAnchor = settingsRoot.findViewById<View>(R.id.card_income_expense_color)
                colorAnchor.requestRectangleOnScreen(
                    Rect(0, 0, colorAnchor.width, colorAnchor.height), true
                )
            }
            instrumentation.waitForIdleSync()
            var colorOptionLabels: List<String> = emptyList()
            var targetColorIndex = 0
            var targetColorLabel = ""
            var originalColorMode = 0
            lateinit var incomeExpenseMenu: PopupWindow
            scenario.onActivity { activity ->
                val settings = currentSettings(activity)
                val settingsRoot = settings.requireView()
                val colorAnchor = settingsRoot.findViewById<View>(R.id.card_income_expense_color)
                assertTrue("color anchor must be attached before click", colorAnchor.isAttachedToWindow)
                assertTrue("color anchor must be shown before click", colorAnchor.isShown)
                assertTrue("color anchor must be laid out before click",
                    colorAnchor.width > 0 && colorAnchor.height > 0)
                val anchorVisible = Rect()
                assertTrue("color anchor must have visible bounds before click",
                    colorAnchor.getGlobalVisibleRect(anchorVisible))
                val visibleFrame = Rect()
                activity.window.decorView.getWindowVisibleDisplayFrame(visibleFrame)
                assertTrue("color anchor must intersect the visible window before click",
                    Rect.intersects(visibleFrame, anchorVisible))
                assertEquals("color anchor must be fully visible horizontally",
                    colorAnchor.width, anchorVisible.width())
                assertEquals("color anchor must be fully visible vertically",
                    colorAnchor.height, anchorVisible.height())
                colorOptionLabels = listOf(
                    R.string.settings_income_expense_color_income_green_expense_red,
                    R.string.settings_income_expense_color_income_red_expense_green,
                    R.string.settings_income_expense_color_both_black
                ).map { activity.getString(it) }
                originalColorMode = IncomeExpenseColorScheme.getMode(activity)
                targetColorIndex = (originalColorMode + 1) % colorOptionLabels.size
                targetColorLabel = colorOptionLabels[targetColorIndex]
                colorAnchor.performClick()
                incomeExpenseMenu = requireNotNull(choicePopup(settings)) {
                    "clicking the visible color row must create the color menu PopupWindow"
                }
                assertTrue("color menu PopupWindow must be showing after click",
                    incomeExpenseMenu.isShowing)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val popup = requireNotNull(choicePopup(currentSettings(activity)))
                assertEquals(incomeExpenseMenu, popup)
                assertTrue("color menu PopupWindow must remain showing after layout", popup.isShowing)
                val content = requireNotNull(popup.contentView)
                assertTrue("color menu content must be attached", content.isAttachedToWindow)
                assertTrue("color menu content must be shown", content.isShown)
                assertTrue("color menu must be a separate window",
                    content.rootView !== activity.window.decorView)
                val menuTexts = (content as ViewGroup).descendants.filterIsInstance<TextView>()
                for (label in colorOptionLabels) {
                    val options = menuTexts.filter { it.text.toString() == label }
                    assertEquals("color menu must show one '$label' option", 1, options.count())
                    val option = options.single()
                    assertTrue("color option '$label' must be visible", option.isShown)
                    assertEquals(View.VISIBLE, option.visibility)
                    assertTrue("color option '$label' must be laid out", option.width > 0 && option.height > 0)
                    val visible = Rect()
                    assertTrue("color option '$label' must have visible bounds", option.getGlobalVisibleRect(visible))
                    assertEquals("color option '$label' must be fully visible horizontally",
                        option.width, visible.width())
                    assertEquals("color option '$label' must be fully visible vertically",
                        option.height, visible.height())
                }
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse("Back must dismiss the color menu", incomeExpenseMenu.isShowing)
                assertFalse("Back with an open color menu must not finish Settings", activity.isFinishing)
                currentSettings(activity)
            }
            scenario.onActivity { activity ->
                val settings = currentSettings(activity)
                val colorAnchor = settings.requireView().findViewById<View>(R.id.card_income_expense_color)
                assertTrue("color anchor must remain visible after menu dismissal", colorAnchor.isShown)
                colorAnchor.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val settings = currentSettings(activity)
                val popup = requireNotNull(choicePopup(settings))
                assertTrue("reopened color menu must be showing", popup.isShowing)
                activity.onBackPressedDispatcher.onBackPressed()
                assertFalse(
                    "Activity back while the color menu is showing must dismiss only the menu",
                    popup.isShowing
                )
                assertFalse("Activity back with the menu open must not finish Settings", activity.isFinishing)
                currentSettings(activity)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val settings = currentSettings(activity)
                val colorAnchor = settings.requireView().findViewById<View>(R.id.card_income_expense_color)
                assertTrue("color anchor must remain visible for option selection", colorAnchor.isShown)
                colorAnchor.performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val settings = currentSettings(activity)
                val popup = requireNotNull(choicePopup(settings))
                assertTrue("reopened color menu must be showing", popup.isShowing)
                val content = requireNotNull(popup.contentView) as ViewGroup
                try {
                    val list = content.descendants.filterIsInstance<ListView>().single()
                    val target = content.descendants.filterIsInstance<TextView>()
                        .single { it.text.toString() == targetColorLabel }
                    val position = list.getPositionForView(target)
                    assertEquals(targetColorIndex, position)
                    list.performItemClick(target, position, list.getItemIdAtPosition(position))
                    assertFalse("choosing an option must dismiss the color menu", popup.isShowing)
                    assertEquals(targetColorIndex, IncomeExpenseColorScheme.getMode(activity))
                    assertEquals(
                        targetColorLabel,
                        settings.requireView().findViewById<TextView>(R.id.text_income_expense_color)
                            .text.toString()
                    )
                    assertFalse("choosing an option must not finish Settings", activity.isFinishing)
                } finally {
                    IncomeExpenseColorScheme.saveMode(activity, originalColorMode)
                }
            }
            scenario.onActivity { activity ->
                activity.findViewById<BottomNavigationView>(R.id.bottom_navigation).selectedItemId = R.id.nav_ledger
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(activity.getColor(R.color.background_light), (fragment?.view?.background as ColorDrawable).color)
            }
        }
    }

    private fun currentSettings(activity: MainActivity): SettingsFragment {
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue("settings page must remain current", fragment is SettingsFragment)
        return fragment as SettingsFragment
    }

    private fun choicePopup(settings: SettingsFragment): PopupWindow? {
        val field = SettingsFragment::class.java.getDeclaredField("settingsChoicePopup")
        field.isAccessible = true
        return field.get(settings) as? PopupWindow
    }
}
