package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.PopupWindow
import android.widget.Toast
import android.widget.EditText
import android.widget.LinearLayout
import android.text.InputType
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.diagnostics.AppDiagnostics
import com.example.cardtally.diagnostics.DiagnosticEvent
import com.example.cardtally.diagnostics.DiagnosticOutcome
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AssetDisplayHelper
import com.example.cardtally.util.LanguageHelper
import com.example.cardtally.util.RecordEntryMode
import com.example.cardtally.util.RecordEntryModePreferences
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences
import com.example.cardtally.util.RecordPhotoSettingsHelper
import com.example.cardtally.util.ScrollTopFabHelper
import com.example.cardtally.util.IncomeExpenseColorScheme
import com.example.cardtally.util.BackupArchiveManager
import com.example.cardtally.util.BackupArchiveManager.LocalBackup
import com.example.cardtally.util.backupPreviewText
import com.example.cardtally.util.DefaultRecordAssetPreferences
import com.example.cardtally.util.ThemeHelper
import java.util.concurrent.Executors

class SettingsFragment : Fragment() {
    private lateinit var cardStartupDestination: View
    private lateinit var textStartupDestination: TextView
    private lateinit var cardAiApiKey: View
    private lateinit var switchAiAssistant: Switch
    private lateinit var switchAiNewSession: Switch
    private lateinit var cardShowAsset: View
    private lateinit var switchShowAsset: Switch
    private lateinit var switchScrollTopFab: Switch
    private lateinit var cardCategory: View
    private lateinit var cardLedgerManagement: View
    private lateinit var cardTheme: View
    private lateinit var textCurrentTheme: TextView
    private lateinit var cardLanguage: View
    private lateinit var cardIncomeExpenseColor: View
    private lateinit var textIncomeExpenseColor: TextView
    private lateinit var textAiApiKeyStatus: TextView
    private lateinit var textAiPromptStatus: TextView
    private lateinit var textAiContextSummary: TextView
    private lateinit var textCurrentLanguage: TextView
    private lateinit var cardRecordPhotoLimit: View
    private lateinit var textRecordPhotoLimit: TextView
    private lateinit var cardRecordEntryMode: View
    private lateinit var textRecordEntryMode: TextView
    private lateinit var cardDefaultExpenseAsset: View
    private lateinit var cardDefaultIncomeAsset: View
    private lateinit var cardRecurringRecords: View
    private lateinit var textDefaultExpenseAsset: TextView
    private lateinit var textDefaultIncomeAsset: TextView
    private lateinit var databaseHelper: DatabaseHelper
    private val transferExecutor = Executors.newSingleThreadExecutor()
    private var pendingExportPassword: CharArray? = null
    private var settingsChoicePopup: PopupWindow? = null

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportPassword ?: return@registerForActivityResult
        pendingExportPassword = null
        if (uri == null) {
            password.fill('\u0000')
            return@registerForActivityResult
        }
        val context = requireContext().applicationContext
        val hostActivity = activity
        transferExecutor.execute {
            AppDiagnostics.event(DiagnosticEvent.LOCAL_EXPORT, DiagnosticOutcome.STARTED)
            val error = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    BackupArchiveManager(context).exportTo(output, password)
                } ?: error("Unable to open export destination")
            }.exceptionOrNull()
            AppDiagnostics.event(DiagnosticEvent.LOCAL_EXPORT,
                if (error == null) DiagnosticOutcome.SUCCEEDED else DiagnosticOutcome.FAILED, error = error)
            password.fill('\u0000')
            hostActivity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                Toast.makeText(context, if (error == null) R.string.settings_export_success else R.string.settings_transfer_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = requireContext().applicationContext
        val host = requireActivity()
        val sourceView = view ?: return@registerForActivityResult
        transferExecutor.execute {
            val backup = runCatching {
                context.contentResolver.openInputStream(uri)?.buffered()?.use {
                    BackupArchiveManager(context).inspectLocal(it)
                }
            }.getOrNull()
            host.runOnUiThread {
                if (!isAdded || view !== sourceView) return@runOnUiThread
                when (backup) {
                    LocalBackup.Encrypted -> passwordDialog(confirm = false) { password -> previewImport(uri, password) }
                    LocalBackup.Zip -> previewImport(uri, null)
                    is LocalBackup.Legacy -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(R.string.legacy_merge_title)
                        .setMessage(R.string.legacy_merge_details)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.settings_backup_merge_confirm) { _, _ ->
                            if (view === sourceView) runImport(uri, null, legacy = backup)
                        }.show()
                    null -> androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setMessage(R.string.local_backup_unreadable)
                        .setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }
    }

    private fun previewImport(uri: Uri, password: CharArray?, useBackupBalances: Boolean = false) {
        val context = requireContext().applicationContext
        val hostActivity = activity
        transferExecutor.execute {
            AppDiagnostics.event(DiagnosticEvent.LOCAL_PREVIEW, DiagnosticOutcome.STARTED)
            val preview = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    BackupArchiveManager(context).importFrom(it, password, dryRun = true,
                        useBackupBalances = useBackupBalances)
                } ?: error("Unable to open import file")
            }
            AppDiagnostics.event(DiagnosticEvent.LOCAL_PREVIEW,
                when {
                    preview.isSuccess -> DiagnosticOutcome.SUCCEEDED
                    preview.exceptionOrNull() is BackupArchiveManager.RecordBalanceConflictException -> DiagnosticOutcome.REJECTED
                    else -> DiagnosticOutcome.FAILED
                },
                error = preview.exceptionOrNull())
            hostActivity?.runOnUiThread {
                if (!isAdded) {
                    password?.fill('\u0000')
                    return@runOnUiThread
                }
                preview.fold(
                    onSuccess = { result ->
                        val details = requireContext().backupPreviewText(result)
                        androidx.appcompat.app.AlertDialog.Builder(requireContext())
                            .setTitle(R.string.settings_backup_preview_title)
                            .setMessage(details)
                            .setNegativeButton(android.R.string.cancel) { _, _ -> password?.fill('\u0000') }
                            .setPositiveButton(R.string.settings_backup_merge_confirm) { _, _ ->
                                runImport(uri, password, approval = result.approval)
                            }
                            .setOnCancelListener { password?.fill('\u0000') }
                            .show()
                    },
                    onFailure = { error ->
                        if (error is BackupArchiveManager.AssetBalanceConflictException &&
                            !useBackupBalances) {
                            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                .setMessage(R.string.settings_backup_asset_conflict_choice)
                                .setNegativeButton(android.R.string.cancel) { _, _ ->
                                    password?.fill('\u0000')
                                }
                                .setPositiveButton(R.string.settings_backup_use_backup_balance) { _, _ ->
                                    previewImport(uri, password, useBackupBalances = true)
                                }
                                .setOnCancelListener { password?.fill('\u0000') }
                                .show()
                        } else {
                            password?.fill('\u0000')
                            val message = when (error) {
                                is BackupArchiveManager.AssetBalanceConflictException -> R.string.settings_backup_asset_conflict
                                is BackupArchiveManager.RecordBalanceConflictException -> R.string.backup_record_balance_conflict
                                is BackupArchiveManager.BackupIntegrityException -> R.string.settings_backup_integrity_failed
                                else -> R.string.settings_import_failed
                            }
                            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                .setMessage(message).setPositiveButton(android.R.string.ok, null).show()
                        }
                    }
                )
            }
        }
    }

    private fun runImport(uri: Uri, password: CharArray?, approval: BackupArchiveManager.PreviewApproval? = null,
                          legacy: LocalBackup.Legacy? = null) {
        val context = requireContext().applicationContext
        val hostActivity = activity
        transferExecutor.execute {
            AppDiagnostics.event(DiagnosticEvent.LOCAL_RESTORE, DiagnosticOutcome.STARTED)
            val result = runCatching {
                val manager = BackupArchiveManager(context)
                // Merge exactly the JSON the user approved. A reopened archive must still be an archive.
                if (legacy != null) manager.mergeLegacy(legacy)
                else context.contentResolver.openInputStream(uri)?.buffered()?.use {
                    val expected = if (password == null) LocalBackup.Zip else LocalBackup.Encrypted
                    if (manager.inspectLocal(it) != expected) throw BackupArchiveManager.PreviewChangedException()
                    manager.importFrom(it, password, approval = requireNotNull(approval))
                } ?: error("Unable to open import file")
            }
            AppDiagnostics.event(DiagnosticEvent.LOCAL_RESTORE,
                when {
                    result.isSuccess -> DiagnosticOutcome.SUCCEEDED
                    result.exceptionOrNull() is BackupArchiveManager.RecordBalanceConflictException ||
                        result.exceptionOrNull() is BackupArchiveManager.PreviewChangedException -> DiagnosticOutcome.REJECTED
                    else -> DiagnosticOutcome.FAILED
                },
                error = result.exceptionOrNull())
            password?.fill('\u0000')
            hostActivity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                if (result.isSuccess && view != null) {
                    LanguageHelper.applySavedLanguage(requireContext())
                    refreshSettingsFromStorage()
                }
                val message = result.fold(
                    onSuccess = {
                        if (it.legacy) getString(R.string.settings_legacy_import_success)
                        else getString(R.string.settings_backup_import_success, it.ledgers, it.categories, it.assets, it.records, it.recurring, it.sessions, it.messages) +
                            "\n" + getString(R.string.settings_backup_balance_events, it.balanceEvents)
                    },
                    onFailure = { error ->
                        when (error) {
                            is BackupArchiveManager.PreviewChangedException ->
                                getString(R.string.backup_preview_changed)
                            is BackupArchiveManager.AssetBalanceConflictException ->
                                getString(R.string.settings_backup_asset_conflict)
                            is BackupArchiveManager.RecordBalanceConflictException ->
                                getString(R.string.backup_record_balance_conflict)
                            is BackupArchiveManager.BackupIntegrityException ->
                                getString(R.string.settings_backup_integrity_failed)
                            else -> getString(R.string.settings_import_failed)
                        }
                    }
                )
                val summary = result.getOrNull()?.takeIf { !it.legacy && it.different > 0 }
                    ?.let { "\n" + getString(R.string.settings_backup_differences, it.different) }.orEmpty()
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setMessage(message + summary)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    private fun passwordDialog(confirm: Boolean, onReady: (CharArray) -> Unit) {
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp(), 8.dp(), 24.dp(), 0)
        }
        fun field(hint: Int) = EditText(requireContext()).apply {
            setHint(hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            container.addView(this)
        }
        val first = field(R.string.settings_backup_password)
        val second = if (confirm) field(R.string.settings_backup_password_confirm) else null
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(if (confirm) R.string.settings_backup_password_title else R.string.settings_backup_password_import_title)
            .apply { if (confirm) setMessage(R.string.settings_backup_password_warning) }
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = first.text.toString()
                if (value.length < 8 || (second != null && value != second.text.toString())) {
                    Toast.makeText(requireContext(), R.string.settings_backup_password_invalid, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                onReady(value.toCharArray())
            }
        }
        dialog.show()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        parentFragmentManager.setFragmentResultListener(
            DefaultRecordAssetPickerBottomSheetFragment.RESULT_KEY,
            this
        ) { _, result ->
            onDefaultRecordAssetSelected(
                result.getLong("selected_id"),
                result.getBoolean("for_income")
            )
        }
        val view = inflater.inflate(R.layout.fragment_settings_v2, container, false)
        com.example.cardtally.util.SettingsRowLayout.bind(view)

        cardStartupDestination = view.findViewById(R.id.card_startup_destination)
        textStartupDestination = view.findViewById(R.id.text_startup_destination)
        cardAiApiKey = view.findViewById(R.id.card_ai_api_key)
        switchAiAssistant = view.findViewById(R.id.switch_ai_assistant)
        switchAiNewSession = view.findViewById(R.id.switch_ai_new_session)
        cardShowAsset = view.findViewById(R.id.card_show_asset)
        switchShowAsset = view.findViewById(R.id.switch_show_asset)
        switchScrollTopFab = view.findViewById(R.id.switch_scroll_top_fab)
        cardCategory = view.findViewById(R.id.card_category)
        cardLedgerManagement = view.findViewById(R.id.card_ledger_management)
        cardTheme = view.findViewById(R.id.card_theme)
        textCurrentTheme = view.findViewById(R.id.text_current_theme)
        cardLanguage = view.findViewById(R.id.card_language)
        cardIncomeExpenseColor = view.findViewById(R.id.card_income_expense_color)
        textIncomeExpenseColor = view.findViewById(R.id.text_income_expense_color)
        textAiApiKeyStatus = view.findViewById(R.id.text_ai_api_key_status)
        textAiPromptStatus = view.findViewById(R.id.text_ai_prompt_status)
        textAiContextSummary = view.findViewById(R.id.text_ai_context_summary)
        textCurrentLanguage = view.findViewById(R.id.text_current_language)
        cardRecordPhotoLimit = view.findViewById(R.id.card_record_photo_limit)
        textRecordPhotoLimit = view.findViewById(R.id.text_record_photo_limit)
        cardRecordEntryMode = view.findViewById(R.id.card_record_entry_mode)
        textRecordEntryMode = view.findViewById(R.id.text_record_entry_mode)
        cardDefaultExpenseAsset = view.findViewById(R.id.card_default_expense_asset)
        cardDefaultIncomeAsset = view.findViewById(R.id.card_default_income_asset)
        cardRecurringRecords = view.findViewById(R.id.card_recurring_records)
        textDefaultExpenseAsset = view.findViewById(R.id.text_default_expense_asset)
        textDefaultIncomeAsset = view.findViewById(R.id.text_default_income_asset)
        databaseHelper = DatabaseHelper(requireContext())

        StartupDestinationPreferences.normalize(requireContext())
        switchAiAssistant.isChecked = AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext())
        switchAiNewSession.isChecked = AiAssistantSettingsHelper.getNewSessionOnEntry(requireContext())
        switchShowAsset.isChecked = AssetDisplayHelper.getShowAsset(requireContext())
        switchScrollTopFab.isChecked = ScrollTopFabHelper.isEnabled(requireContext())

        updateThemeText()
        updateCurrentLanguageText()
        updateAiApiKeyStatus()
        updateAiPromptStatus()
        updateAiContextSummary()
        switchAiNewSession.isChecked = AiAssistantSettingsHelper.getNewSessionOnEntry(requireContext())
        updateRecordPhotoLimitText()
        updateIncomeExpenseColorText()
        updateWeekStartText()
        updateRecordEntryModeText()
        updateStartupDestinationText()
        updateDefaultRecordAssetText()

        cardStartupDestination.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, StartupDestinationSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        switchAiAssistant.setOnClickListener {
            AiAssistantSettingsHelper.saveAiAssistantEnabled(requireContext(), switchAiAssistant.isChecked)
            StartupDestinationPreferences.normalize(requireContext())
            updateStartupDestinationText()
            updateBottomNavigation()
        }

        switchAiNewSession.setOnClickListener {
            AiAssistantSettingsHelper.saveNewSessionOnEntry(requireContext(), switchAiNewSession.isChecked)
        }

        view.findViewById<View>(R.id.card_ai_prompt).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AiAssistantPromptFragment())
                .addToBackStack(null)
                .commit()
        }

        view.findViewById<View>(R.id.card_ai_context).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AiContextSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        switchShowAsset.setOnClickListener {
            AssetDisplayHelper.saveShowAsset(requireContext(), switchShowAsset.isChecked)
            updateBottomNavigation()
        }
        switchScrollTopFab.setOnClickListener {
            ScrollTopFabHelper.saveEnabled(requireContext(), switchScrollTopFab.isChecked)
        }
        val analyticsSwitch = view.findViewById<Switch>(R.id.switch_launch_analytics)
        analyticsSwitch.isChecked = com.example.cardtally.analytics.LaunchAnalytics.enabled(requireContext())
        analyticsSwitch.isEnabled = com.example.cardtally.analytics.LaunchAnalytics.available()
        view.findViewById<TextView>(R.id.text_launch_analytics_hint).setText(
            if (analyticsSwitch.isEnabled) R.string.analytics_hint else R.string.analytics_unavailable)
        view.findViewById<TextView>(R.id.text_launch_analytics_hint).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.analytics_title)
                .setMessage(R.string.analytics_consent)
                .setPositiveButton(android.R.string.ok, null).show()
        }
        analyticsSwitch.setOnClickListener {
            if (!analyticsSwitch.isChecked) {
                com.example.cardtally.analytics.LaunchAnalytics.setEnabled(requireContext(), false)
            } else {
                analyticsSwitch.isChecked = false
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(R.string.analytics_title)
                    .setMessage(R.string.analytics_consent)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.analytics_enable) { _, _ ->
                        if (isAdded && this.view === view) {
                            com.example.cardtally.analytics.LaunchAnalytics.setEnabled(requireContext(), true)
                            analyticsSwitch.isChecked = true
                            com.example.cardtally.analytics.LaunchAnalytics.recordLaunch(requireContext())
                        }
                    }.show()
            }
        }
        cardRecordPhotoLimit.setOnClickListener { showRecordPhotoLimitDialog() }
        cardIncomeExpenseColor.setOnClickListener { showIncomeExpenseColorDialog() }
        view.findViewById<View>(R.id.card_week_start).setOnClickListener { anchor ->
            val days = listOf(java.util.Calendar.SUNDAY, java.util.Calendar.MONDAY)
            showSettingsChoiceMenu(anchor,
                listOf(getString(R.string.week_start_sunday), getString(R.string.week_start_monday)),
                days.indexOf(com.example.cardtally.util.WeekStartPreferences.get(requireContext())), 200) { index ->
                com.example.cardtally.util.WeekStartPreferences.save(requireContext(), days[index])
                updateWeekStartText()
            }
        }
        cardRecordEntryMode.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, RecordEntryModeSettingsFragment())
                .addToBackStack(null)
                .commit()
        }
        cardDefaultExpenseAsset.setOnClickListener { showDefaultRecordAssetPicker(false) }
        cardDefaultIncomeAsset.setOnClickListener { showDefaultRecordAssetPicker(true) }
        cardRecurringRecords.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, RecurringRecordsFragment())
                .addToBackStack(null)
                .commit()
        }

        cardAiApiKey.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AiAssistantSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        cardCategory.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, CategoryManageFragment())
                .addToBackStack(null)
                .commit()
        }

        cardLedgerManagement.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, LedgerManagementFragment.newAssetManagementInstance())
                .addToBackStack(null)
                .commit()
        }

        view.findViewById<View>(R.id.card_cloud_backup).setOnClickListener {
            parentFragmentManager.beginTransaction().replace(R.id.fragment_container, com.example.cardtally.cloud.CloudBackupFragment())
                .addToBackStack(null).commit()
        }
        view.findViewById<View>(R.id.card_about).setOnClickListener {
            parentFragmentManager.beginTransaction().replace(R.id.fragment_container, AboutFragment())
                .addToBackStack(null).commit()
        }

        view.findViewById<View>(R.id.card_bottom_navigation).setOnClickListener {
            parentFragmentManager.beginTransaction().replace(R.id.fragment_container, BottomNavigationSettingsFragment())
                .addToBackStack(null).commit()
        }
        cardTheme.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AppearanceSettingsFragment())
                .addToBackStack(null)
                .commit()
        }
        cardLanguage.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, LanguageSettingsFragment())
                .addToBackStack(null)
                .commit()
        }
        view.findViewById<View>(R.id.card_export_data).setOnClickListener {
            passwordDialog(confirm = true) { password ->
                pendingExportPassword?.fill('\u0000')
                pendingExportPassword = password
                exportLauncher.launch("cardtally-${System.currentTimeMillis()}.ctb")
            }
        }
        view.findViewById<View>(R.id.card_import_data).setOnClickListener {
            importLauncher.launch(arrayOf("application/zip", "application/json", "*/*"))
        }

        return view
    }

    override fun onResume() {
        super.onResume()
        if (view == null || !::textStartupDestination.isInitialized || !::switchScrollTopFab.isInitialized) {
            return
        }
        refreshSettingsFromStorage()
    }

    private fun refreshSettingsFromStorage() {
        val navigationPosition = if (com.example.cardtally.util.BottomNavigationPreferences.isDocked(requireContext()))
            R.string.navigation_style_docked else R.string.navigation_style_floating
        val aiEntryStyle = if (com.example.cardtally.util.BottomNavigationPreferences.getAiEntryStyle(requireContext()) ==
            com.example.cardtally.util.AiEntryStyle.SEPARATE_CIRCLE) R.string.ai_entry_style_circle else R.string.ai_entry_style_menu
        val navigationSummary = if (AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext())) {
            getString(R.string.navigation_style_summary,
                getString(navigationPosition), getString(aiEntryStyle))
        } else {
            getString(R.string.navigation_style_summary_hidden_ai, getString(navigationPosition))
        }
        view?.findViewById<TextView>(R.id.text_bottom_navigation_style)?.text = navigationSummary

        updateThemeText()
        updateCurrentLanguageText()
        updateAiApiKeyStatus()
        updateAiPromptStatus()
        updateAiContextSummary()
        switchAiNewSession.isChecked = AiAssistantSettingsHelper.getNewSessionOnEntry(requireContext())
        updateRecordPhotoLimitText()
        updateIncomeExpenseColorText()
        updateWeekStartText()
        updateRecordEntryModeText()
        updateStartupDestinationText()
        updateDefaultRecordAssetText()
        switchAiAssistant.isChecked = AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext())
        switchShowAsset.isChecked = AssetDisplayHelper.getShowAsset(requireContext())
        switchScrollTopFab.isChecked = ScrollTopFabHelper.isEnabled(requireContext())
    }

    override fun onDestroyView() {
        settingsChoicePopup?.dismiss()
        settingsChoicePopup = null
        if (::databaseHelper.isInitialized) {
            databaseHelper.close()
        }
        super.onDestroyView()
    }

    override fun onDestroy() {
        pendingExportPassword?.fill('\u0000')
        pendingExportPassword = null
        transferExecutor.shutdown()
        super.onDestroy()
    }

    private fun updateCurrentLanguageText() {
        if (!::textCurrentLanguage.isInitialized || !isAdded) return
        textCurrentLanguage.text = LanguageHelper.getCurrentLanguageDisplayName(requireContext())
    }

    private fun updateWeekStartText() {
        view?.findViewById<TextView>(R.id.text_week_start)?.setText(
            if (com.example.cardtally.util.WeekStartPreferences.get(requireContext()) == java.util.Calendar.SUNDAY)
                R.string.week_start_sunday else R.string.week_start_monday)
    }

    private fun updateAiPromptStatus() {
        if (!::textAiPromptStatus.isInitialized || !isAdded) return
        textAiPromptStatus.setText(
            if (AiAssistantSettingsHelper.hasCustomAssistantPrompt(requireContext()))
                R.string.settings_ai_prompt_status_custom
            else R.string.settings_ai_prompt_status_default
        )
    }

    private fun updateAiContextSummary() {
        if (!::textAiContextSummary.isInitialized || !isAdded) return
        val settings = AiAssistantSettingsHelper.getContextSettings(requireContext())
        textAiContextSummary.text = getString(
            R.string.settings_ai_context_summary,
            settings.windowTokens,
            settings.triggerPercent
        )
    }

    private fun updateAiApiKeyStatus() {
        if (!::textAiApiKeyStatus.isInitialized || !isAdded) return
        textAiApiKeyStatus.text = if (AiAssistantSettingsHelper.isMiniMaxConfigComplete(requireContext())) {
            getString(R.string.settings_ai_api_key_status_saved)
        } else {
            getString(R.string.settings_ai_api_key_status_not_set)
        }
    }

    private fun updateRecordEntryModeText() {
        if (!::textRecordEntryMode.isInitialized || !isAdded) return
        textRecordEntryMode.text = getString(
            when (RecordEntryModePreferences.getMode(requireContext())) {
                RecordEntryMode.QUICK -> R.string.record_entry_mode_quick_title
                else -> R.string.record_entry_mode_standard_title
            }
        )
    }

    private fun updateStartupDestinationText() {
        if (!::textStartupDestination.isInitialized || !isAdded) return
        textStartupDestination.text = getString(
            when (StartupDestinationPreferences.normalize(requireContext())) {
                StartupDestination.ADD_RECORD -> R.string.startup_destination_add_record
                StartupDestination.AGENT -> R.string.startup_destination_agent
                else -> R.string.startup_destination_ledger
            }
        )
    }

    private fun updateRecordPhotoLimitText() {
        if (!::textRecordPhotoLimit.isInitialized || !isAdded) return
        textRecordPhotoLimit.text = getString(
            R.string.settings_record_photo_limit_value,
            RecordPhotoSettingsHelper.getMaxPhotos(requireContext())
        )
    }

    private fun updateDefaultRecordAssetText() {
        if (!isAdded) return
        textDefaultExpenseAsset.text = defaultAssetName(DefaultRecordAssetPreferences.getExpenseAssetId(requireContext()))
        textDefaultIncomeAsset.text = defaultAssetName(DefaultRecordAssetPreferences.getIncomeAssetId(requireContext()))
    }

    private fun defaultAssetName(assetId: Long?): String =
        assetId?.let { id -> databaseHelper.getAllAssets().firstOrNull { it.id == id }?.name }
            ?: getString(R.string.settings_default_asset_not_set)

    private fun showDefaultRecordAssetPicker(forIncome: Boolean) {
        val selectedId = if (forIncome) {
            DefaultRecordAssetPreferences.getIncomeAssetId(requireContext())
        } else {
            DefaultRecordAssetPreferences.getExpenseAssetId(requireContext())
        }
        DefaultRecordAssetPickerBottomSheetFragment.newInstance(forIncome, selectedId)
            .show(parentFragmentManager, DefaultRecordAssetPickerBottomSheetFragment.TAG)
    }

    private fun onDefaultRecordAssetSelected(assetId: Long, forIncome: Boolean) {
        if (forIncome) {
            DefaultRecordAssetPreferences.saveIncomeAssetId(requireContext(), assetId)
        } else {
            DefaultRecordAssetPreferences.saveExpenseAssetId(requireContext(), assetId)
        }
        updateDefaultRecordAssetText()
    }

    private fun showRecordPhotoLimitDialog() {
        val labels = (1..9).map { getString(R.string.settings_record_photo_limit_value, it) }
        showSettingsChoiceMenu(cardRecordPhotoLimit, labels,
            RecordPhotoSettingsHelper.getMaxPhotos(requireContext()) - 1, 200) { position ->
            RecordPhotoSettingsHelper.saveMaxPhotos(requireContext(), position + 1)
            updateRecordPhotoLimitText()
        }
    }

    private fun showSettingsChoiceMenu(anchor: View, labels: List<String>, selected: Int,
        widthDp: Int, onSelected: (Int) -> Unit) {
        settingsChoicePopup?.dismiss()
        settingsChoicePopup = com.example.cardtally.util.SettingsChoiceMenu.show(
            anchor, labels, selected, widthDp, { settingsChoicePopup = null }, onSelected)
    }

    private fun updateIncomeExpenseColorText() {
        if (!::textIncomeExpenseColor.isInitialized || !isAdded) return
        textIncomeExpenseColor.text = when (IncomeExpenseColorScheme.getMode(requireContext())) {
            IncomeExpenseColorScheme.INCOME_GREEN_EXPENSE_RED -> getString(R.string.settings_income_expense_color_income_green_expense_red)
            IncomeExpenseColorScheme.BOTH_BLACK -> getString(R.string.settings_income_expense_color_both_black)
            else -> getString(R.string.settings_income_expense_color_income_red_expense_green)
        }
    }

    private fun updateThemeText() {
        textCurrentTheme.setText(when (ThemeHelper.getTheme(requireContext())) {
            ThemeHelper.THEME_DARK -> R.string.theme_dark
            ThemeHelper.THEME_SYSTEM -> R.string.theme_system
            ThemeHelper.THEME_WALLPAPER -> when (ThemeHelper.getWallpaperPalette(requireContext())) {
                ThemeHelper.THEME_LIGHT -> R.string.theme_wallpaper_light
                ThemeHelper.THEME_SYSTEM -> R.string.theme_wallpaper_system
                else -> R.string.theme_wallpaper_dark
            }
            else -> R.string.theme_light
        })
    }

    private fun showIncomeExpenseColorDialog() {
        val labels = listOf(
            getString(R.string.settings_income_expense_color_income_green_expense_red),
            getString(R.string.settings_income_expense_color_income_red_expense_green),
            getString(R.string.settings_income_expense_color_both_black)
        )
        showSettingsChoiceMenu(cardIncomeExpenseColor, labels,
            IncomeExpenseColorScheme.getMode(requireContext()), 280) { index ->
            IncomeExpenseColorScheme.saveMode(requireContext(), index)
            updateIncomeExpenseColorText()
        }
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private fun updateBottomNavigation() {
        (activity as? MainActivity)?.refreshBottomNavigationStyle()
    }
}
