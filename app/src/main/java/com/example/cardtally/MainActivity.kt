package com.example.cardtally

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import java.util.WeakHashMap
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AssetDisplayHelper
import com.example.cardtally.util.AiEntryPosition
import com.example.cardtally.util.BottomNavigationPreferences
import com.example.cardtally.util.LanguageHelper
import com.example.cardtally.util.AiChatArchiveScheduler
import com.example.cardtally.util.RecurringRecordScheduler
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.example.cardtally.util.ThemeHelper
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.view.AiNavigationButton
import com.example.cardtally.view.BottomNavigationShellRenderer
import com.example.cardtally.view.ElasticBottomNavigationView

class MainActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LanguageHelper.attachLanguageContext(newBase))
    }

    override fun onResume() {
        super.onResume()
        AppDiagnostics.event(DiagnosticEvent.FOREGROUND)
        com.example.cardtally.analytics.LaunchAnalytics.recordLaunch(this)
    }

    override fun onStop() {
        super.onStop()
        AppDiagnostics.event(DiagnosticEvent.BACKGROUND)
        if (!isChangingConfigurations && !com.example.cardtally.util.LauncherIconHelper.sync(this)) {
            android.widget.Toast.makeText(this, R.string.launcher_icon_apply_failed, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private lateinit var bottomNavigationView: ElasticBottomNavigationView
    private lateinit var navShell: LinearLayout
    private lateinit var aiNavigationButton: AiNavigationButton
    private lateinit var fragmentContainer: View
    private lateinit var localeTransitionOverlay: View
    private val floatingViewBaselines = WeakHashMap<View, Int>()
    private var pendingPrimaryDestination: Int? = null
    private var backNavigationPending = false
    private var lastNavShellWidth = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)
        // AppCompat may reapply the base theme when resolving night mode during super.onCreate.
        // Apply the current opacity afterwards, before any views (including restored fragments) inflate.
        applyCardOpacity()
        setContentView(R.layout.activity_main)
        if (ThemeHelper.getTheme(this) == ThemeHelper.THEME_WALLPAPER) {
            com.example.cardtally.util.WallpaperHelper.bindImage(findViewById(R.id.image_wallpaper))
            findViewById<View>(R.id.wallpaper_background).visibility = View.VISIBLE
        }

        bottomNavigationView = findViewById(R.id.bottom_navigation)
        navShell = findViewById(R.id.nav_shell)
        aiNavigationButton = findViewById(R.id.ai_navigation_button)
        aiNavigationButton.setOnClickListener { openPrimaryDestination(R.id.nav_agent) }
        fragmentContainer = findViewById(R.id.fragment_container)
        localeTransitionOverlay = findViewById(R.id.locale_transition_overlay)
        navShell.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val width = right - left
            if (width != oldRight - oldLeft || width != lastNavShellWidth) {
                lastNavShellWidth = width
                updateBottomNavigationDockWidth()
            }
            applyFloatingNavigationInsets()
        }

        updateBottomNavigationVisibility()
        handlePendingLocaleTransition()

        supportFragmentManager.registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
                if (f.id == R.id.fragment_container) {
                    pendingPrimaryDestination = null
                    backNavigationPending = false
                    AppDiagnostics.event(DiagnosticEvent.SCREEN, screen = f.javaClass)
                    updateBottomNavigationForFragment(f)
                }
            }
        }, false)
        supportFragmentManager.addOnBackStackChangedListener {
            backNavigationPending = false
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pendingPrimaryDestination != null || backNavigationPending) return
                if (supportFragmentManager.backStackEntryCount > 0) {
                    backNavigationPending = true
                    supportFragmentManager.popBackStack()
                    return
                }
                val current = supportFragmentManager.findFragmentById(R.id.fragment_container)
                if (current is AgentFragment) {
                    // AI cold start has no origin page: Back first lands on Ledger, then exits.
                    openDestinationWithoutHistory(R.id.nav_ledger)
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
        
        bottomNavigationView.setOnItemSelectedListener { item ->
            openPrimaryDestination(item.itemId)
        }

        bottomNavigationView.setOnItemReselectedListener { }

        val restoredFragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val restoredDestination = when (restoredFragment) {
            is AssetFragment -> R.id.nav_asset
            is StatisticsFragment -> R.id.nav_statistics
            is SettingsFragment, is AppearanceSettingsFragment, is AboutFragment,
            is BottomNavigationSettingsFragment, is StartupDestinationSettingsFragment,
            is AiAssistantSettingsFragment, is AiAssistantPromptFragment,
            is AiContextSettingsFragment,
            is com.example.cardtally.cloud.CloudBackupFragment -> R.id.nav_settings
            else -> R.id.nav_ledger
        }
        bottomNavigationView.menu.findItem(restoredDestination).isChecked = true
        if (restoredFragment != null && !isPrimaryPage(restoredFragment)) {
            // Do not flash the navigation shell while a restored secondary or AI page inflates.
            setNavigationShellVisible(false)
        }

        if (savedInstanceState == null) {
            val startupDestination = StartupDestinationPreferences.normalize(this)
            val initialFragment = when (startupDestination) {
                StartupDestination.ADD_RECORD -> {
                    setNavigationShellVisible(false)
                    AddRecordFragment()
                }
                StartupDestination.AGENT -> {
                    setNavigationShellVisible(false)
                    newAgentEntryFragment()
                }
                StartupDestination.LEDGER -> LedgerFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, initialFragment)
                .commit()
        } else {
            restoredFragment?.let {
                updateBottomNavigationForFragment(it)
            }
        }
    }

    private fun isPrimaryPage(fragment: Fragment?): Boolean =
        fragment is LedgerFragment || fragment is AssetFragment ||
            fragment is StatisticsFragment || fragment is SettingsFragment

    private fun setNavigationShellVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        if (navShell.visibility != visibility) navShell.visibility = visibility
        if (bottomNavigationView.visibility != visibility) bottomNavigationView.visibility = visibility
    }

    private fun openPrimaryDestination(destination: Int): Boolean {
        if (destination == R.id.nav_agent) return openAiAssistant()
        val fragment = when (destination) {
            R.id.nav_ledger -> LedgerFragment()
            R.id.nav_asset -> AssetFragment()
            R.id.nav_statistics -> StatisticsFragment()
            R.id.nav_settings -> SettingsFragment()
            else -> return false
        }
        val current = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (pendingPrimaryDestination == destination ||
            (pendingPrimaryDestination == null && current?.javaClass == fragment.javaClass)) return true
        if (current is AgentFragment) {
            supportFragmentManager.popBackStackImmediate(
                AI_BACK_STACK_NAME,
                FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        }
        pendingPrimaryDestination = destination
        supportFragmentManager.beginTransaction().replace(R.id.fragment_container, fragment)
            .runOnCommit {
                if (pendingPrimaryDestination == destination) pendingPrimaryDestination = null
            }.commit()
        return true
    }

    private fun openAiAssistant(): Boolean {
        val current = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (current is AgentFragment || pendingPrimaryDestination == R.id.nav_agent) return true
        pendingPrimaryDestination = R.id.nav_agent
        // Hide the entire shell before the transaction so tapping either AI entry never
        // flashes the bottom bar over the immersive page. The pending guard is cleared by
        // onFragmentResumed: runOnCommit cannot be combined with addToBackStack.
        setNavigationShellVisible(false)
        refreshBottomNavigationStyle()
        val fragment = newAgentEntryFragment()
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .addToBackStack(AI_BACK_STACK_NAME)
            .commit()
        return true
    }

    private fun newAgentEntryFragment(): AgentFragment =
        if (AiAssistantSettingsHelper.getNewSessionOnEntry(this)) {
            AgentFragment.newEntryInstance()
        } else {
            AgentFragment()
        }

    private fun openDestinationWithoutHistory(destination: Int) {
        if (pendingPrimaryDestination != null || backNavigationPending) return
        val fragment = when (destination) {
            R.id.nav_ledger -> LedgerFragment()
            else -> return
        }
        pendingPrimaryDestination = destination
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .runOnCommit {
                if (pendingPrimaryDestination == destination) pendingPrimaryDestination = null
            }.commit()
    }

    private fun applyTheme() {
        val mode = ThemeHelper.getTheme(this)
        ThemeHelper.applyThemeMode(mode, ThemeHelper.getWallpaperPalette(this))
        setTheme(ThemeHelper.getThemeResId(mode))
    }

    private fun applyCardOpacity() {
        if (ThemeHelper.getTheme(this) == ThemeHelper.THEME_WALLPAPER) {
            theme.applyStyle(ThemeHelper.getCardOpacityOverlayResId(ThemeHelper.getCardOpacity(this)), true)
        }
    }

    override fun onStart() {
        super.onStart()
        DatabaseHelper(this).also {
            it.processDueRecurringRecordsForAllLedgers()
            it.close()
        }
        RecurringRecordScheduler.schedule(this)
        AiChatArchiveScheduler.onAppStart(this)
    }

    private fun handlePendingLocaleTransition() {
        if (!LanguageHelper.consumePendingLocaleTransition(this)) {
            localeTransitionOverlay.visibility = View.GONE
            return
        }

        localeTransitionOverlay.alpha = 1f
        localeTransitionOverlay.visibility = View.VISIBLE

        fragmentContainer.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (fragmentContainer.viewTreeObserver.isAlive) {
                    fragmentContainer.viewTreeObserver.removeOnPreDrawListener(this)
                }
                fragmentContainer.post {
                    localeTransitionOverlay.animate()
                        .alpha(0f)
                        .setDuration(120)
                        .withEndAction {
                            localeTransitionOverlay.visibility = View.GONE
                            localeTransitionOverlay.alpha = 1f
                        }
                        .start()
                }
                return true
            }
        })
    }

    private fun currentCheckedDestination(): Int? {
        val menu = bottomNavigationView.menu
        return (0 until menu.size()).map { menu.getItem(it) }.firstOrNull { it.isChecked }?.itemId
    }

    private fun updateBottomNavigationVisibility() {
        BottomNavigationShellRenderer.rebuildMenu(
            bottomNavigationView,
            BottomNavigationPreferences.getMenuOrder(this),
            currentCheckedDestination()
        )
        val showAiAssistant = AiAssistantSettingsHelper.getAiAssistantEnabled(this)
        val showAsset = AssetDisplayHelper.getShowAsset(this)
        val aiStyle = BottomNavigationPreferences.getAiEntryStyle(this)
        BottomNavigationShellRenderer.applyVisibility(
            bottomNavigationView,
            aiNavigationButton,
            showAiAssistant,
            showAsset,
            aiStyle
        )
    }

    private fun syncNavigationSelection() {
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val destination = when (fragment) {
            is LedgerFragment -> R.id.nav_ledger
            is StatisticsFragment -> R.id.nav_statistics
            is AssetFragment -> R.id.nav_asset
            is SettingsFragment -> R.id.nav_settings
            else -> null
        }
        val selected = destination ?: currentCheckedDestination() ?: R.id.nav_ledger
        BottomNavigationShellRenderer.applySelection(
            bottomNavigationView,
            aiNavigationButton,
            selected
        )
    }

    private fun updateBottomNavigationForFragment(fragment: Fragment) {
        val isTopLevel = isPrimaryPage(fragment)
        setNavigationShellVisible(isTopLevel)
        refreshBottomNavigationStyle()
        fragment.view?.post { applyFloatingNavigationInsets() }
    }

    private fun applyNavigationShellAppearance() {
        val docked = BottomNavigationPreferences.isDocked(this)
        val separateAi = aiNavigationButton.visibility == View.VISIBLE
        val aiOnLeft = BottomNavigationPreferences.getAiEntryPosition(this) == AiEntryPosition.LEFT
        val availableWidth = navShell.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        lastNavShellWidth = availableWidth
        BottomNavigationShellRenderer.applyAppearance(
            navShell,
            aiNavigationButton,
            bottomNavigationView,
            docked,
            separateAi,
            aiOnLeft,
            availableWidth
        )
    }

    private fun updateBottomNavigationDockWidth() {
        if (!::navShell.isInitialized || !::aiNavigationButton.isInitialized ||
            !::bottomNavigationView.isInitialized) return
        applyNavigationShellAppearance()
    }

    fun refreshBottomNavigationStyle() {
        updateBottomNavigationVisibility()
        syncNavigationSelection()
        applyNavigationShellAppearance()
        val docked = BottomNavigationPreferences.isDocked(this)
        val pageParams = fragmentContainer.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        val reserve = docked && navShell.visibility == View.VISIBLE
        pageParams.bottomToTop = if (reserve) R.id.nav_shell else androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
        pageParams.bottomToBottom = if (reserve) androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET else androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
        fragmentContainer.layoutParams = pageParams
        navShell.post { applyFloatingNavigationInsets() }
    }

    internal fun applyFloatingNavigationInsets() {
        val fragment = supportFragmentManager.findFragmentById(R.id.fragment_container) ?: return
        val root = fragment.view ?: return
        val dockedVisible = navShell.visibility == View.VISIBLE && com.example.cardtally.util.BottomNavigationPreferences.isDocked(this)
        val inset = if (navShell.visibility == View.VISIBLE && !dockedVisible) navShell.height else 0
        // Only scrolling tails and anchored controls reserve room. The page canvas stays full-screen.
        for (id in intArrayOf(R.id.fab_add, R.id.fab_scroll_top)) {
            val fab = root.findViewById<View>(id) ?: continue
            val params = fab.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
            val baseline = floatingViewBaselines.getOrPut(fab) { params.bottomMargin }
            val target = baseline + inset
            if (params.bottomMargin != target) {
                params.bottomMargin = target
                fab.layoutParams = params
            }
        }
        if (fragment !is LedgerFragment && fragment !is StatisticsFragment &&
            fragment !is AssetFragment && fragment !is SettingsFragment) return
        val tail = com.example.cardtally.util.NavigationScrollTail.resolve(
            inset, navShell.paddingTop,
            resources.getDimensionPixelSize(R.dimen.navigation_scroll_gap)
        )
        fun updateScrollTail(view: View) {
            val pageScroll = when (fragment) {
                is LedgerFragment -> view is androidx.recyclerview.widget.RecyclerView && view.id == R.id.recycler_records
                is StatisticsFragment -> view is androidx.core.widget.NestedScrollView && view.id == R.id.scroll_content
                is AssetFragment -> view is androidx.core.widget.NestedScrollView && view.id == R.id.asset_content_scroll
                is SettingsFragment -> view === root && view is android.widget.ScrollView
                else -> false
            }
            if (pageScroll) {
                // Only whole-page containers: never pad day lists, chart pages or asset groups.
                if (view.paddingBottom != tail) view.setPaddingRelative(
                    view.paddingStart, view.paddingTop, view.paddingEnd, tail
                )
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) updateScrollTail(view.getChildAt(index))
        }
        updateScrollTail(root)
    }

    private companion object {
        const val AI_BACK_STACK_NAME = "ai_assistant"
    }
}
