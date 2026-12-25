package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.ai.AiChatArchivePolicy
import com.example.cardtally.ai.AiChatAutoArchiveSettings
import com.example.cardtally.ai.AiRecordAuditStore
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.ai.AiRecordLocalDirectory
import com.google.android.material.materialswitch.MaterialSwitch
import com.example.cardtally.network.AiThinkingEffort
import com.example.cardtally.network.AiThinkingProfiles
import com.example.cardtally.network.ApiEndpoints
import com.example.cardtally.network.ApiModelClient
import com.example.cardtally.network.ApiModelsResult
import com.example.cardtally.network.MiniMaxConfig
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.AiChatArchiveScheduler
import com.example.cardtally.util.StartupDestinationPreferences
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import okhttp3.Call

class AiAssistantSettingsFragment : Fragment() {
    private lateinit var editAiApiKey: EditText
    private lateinit var editAiModel: MaterialAutoCompleteTextView
    private lateinit var modelInput: TextInputLayout
    private lateinit var editAiThinkingEffort: MaterialAutoCompleteTextView
    private lateinit var layoutAiThinkingEffort: TextInputLayout
    private lateinit var textAiThinkingEffortHint: TextView
    private lateinit var editAiRequestUrl: EditText
    private lateinit var buttonSaveAiApiKey: MaterialButton
    private lateinit var buttonFetchModels: MaterialButton
    private lateinit var textAiSettingsStatus: TextView
    private lateinit var switchAiAutoArchive: MaterialSwitch
    private lateinit var editAiAutoArchiveDays: EditText
    private lateinit var buttonSaveAiAutoArchive: MaterialButton
    private var updatingAutoArchiveSwitch = false
    private val modelClient = ApiModelClient()
    private var modelCall: Call? = null
    private var requestGeneration = 0L
    private var models = emptyList<String>()
    private var thinkingOptions: List<AiThinkingEffort> = emptyList()
    private var selectedThinkingEffort: AiThinkingEffort = AiThinkingEffort.SERVER_DEFAULT
    private var savedRequestUrl = ""
    private var loading = false
    private var auditDialog: AlertDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_ai_assistant_settings, container, false)
        root.findViewById<TextView>(R.id.text_title).text = getString(R.string.ai_settings_title)
        val assistantSwitch = root.findViewById<MaterialSwitch>(R.id.switch_ai_assistant)
        assistantSwitch.isChecked = AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext())
        assistantSwitch.setOnCheckedChangeListener { _, enabled ->
            AiAssistantSettingsHelper.saveAiAssistantEnabled(requireContext(), enabled)
            StartupDestinationPreferences.normalize(requireContext())
            (activity as? MainActivity)?.refreshBottomNavigationStyle()
        }
        val newSessionSwitch = root.findViewById<MaterialSwitch>(R.id.switch_ai_new_session)
        newSessionSwitch.isChecked = AiAssistantSettingsHelper.getNewSessionOnEntry(requireContext())
        newSessionSwitch.setOnCheckedChangeListener { _, enabled ->
            AiAssistantSettingsHelper.saveNewSessionOnEntry(requireContext(), enabled)
        }
        val promptStatus = root.findViewById<TextView>(R.id.text_ai_prompt_status)
        val contextSummary = root.findViewById<TextView>(R.id.text_ai_context_summary)
        promptStatus.setText(
            if (AiAssistantSettingsHelper.hasCustomAssistantPrompt(requireContext()))
                R.string.settings_ai_prompt_status_custom else R.string.settings_ai_prompt_status_default
        )
        val contextSettings = AiAssistantSettingsHelper.getContextSettings(requireContext())
        contextSummary.text = getString(
            R.string.settings_ai_context_summary,
            contextSettings.windowTokens,
            contextSettings.triggerPercent
        )
        root.findViewById<View>(R.id.card_ai_prompt).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AiAssistantPromptFragment())
                .addToBackStack(null)
                .commit()
        }
        root.findViewById<View>(R.id.card_ai_context).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, AiContextSettingsFragment())
                .addToBackStack(null)
                .commit()
        }
        editAiApiKey = root.findViewById(R.id.edit_ai_api_key)
        editAiModel = root.findViewById(R.id.edit_ai_model)
        modelInput = root.findViewById(R.id.layout_ai_model)
        editAiThinkingEffort = root.findViewById(R.id.edit_ai_thinking_effort)
        layoutAiThinkingEffort = root.findViewById(R.id.layout_ai_thinking_effort)
        textAiThinkingEffortHint = root.findViewById(R.id.text_ai_thinking_effort_hint)
        editAiRequestUrl = root.findViewById(R.id.edit_ai_base_url)
        buttonSaveAiApiKey = root.findViewById(R.id.button_save_ai_api_key)
        buttonFetchModels = root.findViewById(R.id.button_fetch_ai_models)
        textAiSettingsStatus = root.findViewById(R.id.text_ai_settings_status)
        switchAiAutoArchive = root.findViewById(R.id.switch_ai_auto_archive)
        editAiAutoArchiveDays = root.findViewById(R.id.edit_ai_auto_archive_days)
        buttonSaveAiAutoArchive = root.findViewById(R.id.button_save_ai_auto_archive)
        val toolsSwitch = root.findViewById<MaterialSwitch>(R.id.switch_ai_record_tools)
        toolsSwitch.isChecked = AiAssistantSettingsHelper.getRecordToolsEnabled(requireContext())
        toolsSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked) {
                AiAssistantSettingsHelper.saveRecordToolsEnabled(requireContext(), false)
                return@setOnCheckedChangeListener
            }
            val appContext = requireContext()
            val config = AiAssistantSettingsHelper.getMiniMaxConfig(appContext)
            val ledgerId = DatabaseHelper(appContext).getCurrentLedger()?.id
            if (!AiAssistantSettingsHelper.getTextDirectorySharingPreference(appContext) ||
                !AiAssistantSettingsHelper.isMiniMaxConfigComplete(appContext) || ledgerId == null
            ) {
                AiAssistantSettingsHelper.saveRecordToolsEnabled(appContext, true)
                return@setOnCheckedChangeListener
            }
            val directoryFingerprint = textDirectoryFingerprint(appContext, ledgerId)
            showDirectoryConsentDialog(
                config, ledgerId,
                onGranted = {
                    AiAssistantSettingsHelper.saveRecordToolsEnabled(appContext, true)
                    AiAssistantSettingsHelper.saveTextDirectoryConsent(
                        appContext, config, ledgerId, true, directoryFingerprint
                    )
                },
                onWithoutSharing = {
                    AiAssistantSettingsHelper.saveTextDirectorySharingPreference(appContext, false)
                    AiAssistantSettingsHelper.saveRecordToolsEnabled(appContext, true)
                    root.findViewById<MaterialSwitch>(R.id.switch_ai_directory_sharing).isChecked = false
                },
                onCancel = {
                    toolsSwitch.isChecked = false
                }
            )
        }
        val directorySwitch = root.findViewById<MaterialSwitch>(R.id.switch_ai_directory_sharing)
        directorySwitch.isChecked =
            AiAssistantSettingsHelper.getTextDirectorySharingPreference(requireContext())
        directorySwitch.setOnCheckedChangeListener { _, checked ->
            val appContext = requireContext()
            if (!checked) {
                AiAssistantSettingsHelper.saveTextDirectorySharingPreference(appContext, false)
                return@setOnCheckedChangeListener
            }
            val config = AiAssistantSettingsHelper.getMiniMaxConfig(appContext)
            val ledgerId = DatabaseHelper(appContext).getCurrentLedger()?.id
            if (!AiAssistantSettingsHelper.getRecordToolsEnabled(appContext) ||
                !AiAssistantSettingsHelper.isMiniMaxConfigComplete(appContext) || ledgerId == null
            ) {
                AiAssistantSettingsHelper.saveTextDirectorySharingPreference(appContext, true)
                return@setOnCheckedChangeListener
            }
            val directoryFingerprint = textDirectoryFingerprint(appContext, ledgerId)
            showDirectoryConsentDialog(
                config, ledgerId,
                onGranted = {
                    AiAssistantSettingsHelper.saveTextDirectorySharingPreference(appContext, true)
                    AiAssistantSettingsHelper.saveTextDirectoryConsent(
                        appContext, config, ledgerId, true, directoryFingerprint
                    )
                },
                onWithoutSharing = {
                    AiAssistantSettingsHelper.saveTextDirectorySharingPreference(appContext, false)
                    directorySwitch.isChecked = false
                },
                onCancel = {
                    directorySwitch.isChecked = false
                }
            )
        }
        val autoArchive = AiAssistantSettingsHelper.getAutoArchiveSettings(requireContext())
        setAutoArchiveControls(autoArchive.enabled, autoArchive.days)
        switchAiAutoArchive.setOnCheckedChangeListener { _, checked ->
            if (updatingAutoArchiveSwitch) return@setOnCheckedChangeListener
            val saved = AiAssistantSettingsHelper.getAutoArchiveSettings(requireContext())
            if (!checked) {
                if (AiAssistantSettingsHelper.saveAutoArchiveSettings(
                        requireContext(), saved.copy(enabled = false)
                    )
                ) {
                    setAutoArchiveControls(false, saved.days)
                    AiChatArchiveScheduler.applySettings(requireContext())
                }
                return@setOnCheckedChangeListener
            }
            val days = parseAutoArchiveDays()
            if (days == null) {
                editAiAutoArchiveDays.error = getString(R.string.ai_auto_archive_days_error)
                setAutoArchiveControls(false, saved.days)
                return@setOnCheckedChangeListener
            }
            if (AiAssistantSettingsHelper.saveAutoArchiveSettings(
                    requireContext(), AiChatAutoArchiveSettings(enabled = true, days = days)
                )
            ) {
                setAutoArchiveControls(true, days)
                AiChatArchiveScheduler.applySettings(requireContext())
            }
        }
        buttonSaveAiAutoArchive.setOnClickListener { saveAutoArchiveDays() }
        root.findViewById<View>(R.id.button_ai_record_audit).setOnClickListener { showRecordAudit() }
        editAiModel.keyListener = null
        editAiThinkingEffort.keyListener = null
        loading = false
        models = emptyList()

        root.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        val saved = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        savedRequestUrl = saved.requestUrl
        editAiRequestUrl.setText(saved.requestUrl)
        editAiApiKey.setText(saved.apiKey)
        setModels(if (saved.isComplete()) listOf(saved.model) else emptyList(), saved.model)
        configureThinkingEffort(editAiModel.text.toString(), effectiveRequestUrl(), saved.thinkingEffort)
        textAiSettingsStatus.setText(
            if (saved.isComplete()) R.string.ai_settings_saved_status else R.string.ai_settings_models_prompt
        )
        editAiRequestUrl.doAfterTextChanged { invalidateModels() }
        editAiApiKey.doAfterTextChanged { invalidateModels() }
        editAiModel.setOnItemClickListener { _, _, _, _ ->
            // A different model must not inherit a previous model's thinking-effort choice.
            selectedThinkingEffort = AiThinkingEffort.SERVER_DEFAULT
            configureThinkingEffort(
                editAiModel.text.toString(), effectiveRequestUrl(), AiThinkingEffort.SERVER_DEFAULT
            )
            updateButtons()
        }
        editAiThinkingEffort.setOnItemClickListener { _, _, position, _ ->
            selectedThinkingEffort = thinkingOptions.getOrNull(position) ?: AiThinkingEffort.SERVER_DEFAULT
            editAiThinkingEffort.setText(getString(thinkingLabelRes(selectedThinkingEffort)), false)
        }
        buttonFetchModels.setOnClickListener { fetchModels(root) }
        buttonSaveAiApiKey.setOnClickListener { saveConfiguration() }
        updateButtons()
        return root
    }

    private fun textDirectoryFingerprint(context: android.content.Context, ledgerId: Long): String =
        DatabaseHelper(context, ledgerId).use { AiRecordLocalDirectory.current(it).scopeFingerprint() }

    private fun showDirectoryConsentDialog(
        config: MiniMaxConfig,
        ledgerId: Long,
        onGranted: () -> Unit,
        onWithoutSharing: () -> Unit,
        onCancel: () -> Unit
    ) {
        val message = getString(
            R.string.ai_directory_share_consent_body,
            AiAssistantSettingsHelper.serviceDestinationLabel(config),
            config.model
        )
        AppDialogs.alertBuilder(requireContext())
            .setTitle(R.string.ai_directory_share_consent_title)
            .setMessage(message)
            .setPositiveButton(R.string.ai_directory_share_allow) { _, _ ->
                val currentLedgerId = DatabaseHelper(requireContext()).getCurrentLedger()?.id
                if (currentLedgerId == ledgerId &&
                    AiAssistantSettingsHelper.getMiniMaxConfig(requireContext()) == config
                ) onGranted() else onCancel()
            }
            .setNegativeButton(R.string.ai_directory_share_no) { _, _ -> onWithoutSharing() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun setAutoArchiveControls(enabled: Boolean, days: Int) {
        updatingAutoArchiveSwitch = true
        switchAiAutoArchive.isChecked = enabled
        updatingAutoArchiveSwitch = false
        editAiAutoArchiveDays.setText(days.toString())
        editAiAutoArchiveDays.error = null
        editAiAutoArchiveDays.isEnabled = enabled
        buttonSaveAiAutoArchive.isEnabled = enabled
        buttonSaveAiAutoArchive.alpha = if (enabled) 1f else 0.5f
    }

    private fun parseAutoArchiveDays(): Int? {
        val value = editAiAutoArchiveDays.text.toString().trim().toIntOrNull()
        return value?.takeIf(AiChatArchivePolicy::isValidDays)
    }

    private fun saveAutoArchiveDays() {
        val days = parseAutoArchiveDays()
        if (days == null) {
            editAiAutoArchiveDays.error = getString(R.string.ai_auto_archive_days_error)
            return
        }
        if (!AiAssistantSettingsHelper.saveAutoArchiveSettings(
                requireContext(), AiChatAutoArchiveSettings(enabled = true, days = days)
            )
        ) return
        editAiAutoArchiveDays.error = null
        AiChatArchiveScheduler.applySettings(requireContext())
        Toast.makeText(requireContext(), R.string.ai_auto_archive_saved, Toast.LENGTH_SHORT).show()
    }

    private fun setModels(values: List<String>, selected: String = "") {
        models = values
        editAiModel.setAdapter(ArrayAdapter(requireContext(), R.layout.item_ai_model, values))
        editAiModel.setText(selected.takeIf { it in values }.orEmpty(), false)
        modelInput.isEnabled = values.isNotEmpty()
    }

    private fun invalidateModels() {
        requestGeneration++
        modelCall?.cancel()
        modelCall = null
        loading = false
        setModels(emptyList())
        selectedThinkingEffort = AiThinkingEffort.SERVER_DEFAULT
        configureThinkingEffort("", effectiveRequestUrl(), AiThinkingEffort.SERVER_DEFAULT)
        editAiRequestUrl.error = null
        editAiApiKey.error = null
        textAiSettingsStatus.setText(R.string.ai_settings_models_prompt)
        updateButtons()
    }

    private fun effectiveRequestUrl(): String {
        val raw = editAiRequestUrl.text.toString()
        val endpoints = ApiEndpoints.from(raw) ?: return ""
        return if (raw.trim() == savedRequestUrl) savedRequestUrl else endpoints.chat.toString()
    }

    private fun configureThinkingEffort(model: String, requestUrl: String, selected: AiThinkingEffort) {
        val supported = AiThinkingProfiles.supports(model, requestUrl)
        thinkingOptions = AiThinkingProfiles.availableEfforts(model, requestUrl)
        selectedThinkingEffort = AiThinkingProfiles.normalize(model, requestUrl, selected)
        val labels = thinkingOptions.map { getString(thinkingLabelRes(it)) }
        editAiThinkingEffort.setAdapter(ArrayAdapter(requireContext(), R.layout.item_ai_model, labels))
        editAiThinkingEffort.setText(getString(thinkingLabelRes(selectedThinkingEffort)), false)
        textAiThinkingEffortHint.setText(
            when {
                model.isBlank() -> R.string.ai_settings_thinking_effort_hint_no_model
                !supported -> R.string.ai_settings_thinking_effort_hint_unsupported
                else -> R.string.ai_settings_thinking_effort_hint_supported
            }
        )
    }

    private fun thinkingLabelRes(effort: AiThinkingEffort): Int = when (effort) {
        AiThinkingEffort.SERVER_DEFAULT -> R.string.ai_settings_thinking_default
        AiThinkingEffort.NONE -> R.string.ai_settings_thinking_none
        AiThinkingEffort.LOW -> R.string.ai_settings_thinking_low
        AiThinkingEffort.HIGH -> R.string.ai_settings_thinking_high
        AiThinkingEffort.MAX -> R.string.ai_settings_thinking_max
    }

    private fun fetchModels(root: View) {
        val endpoints = ApiEndpoints.from(editAiRequestUrl.text.toString())
        if (endpoints == null) {
            editAiRequestUrl.error = getString(R.string.ai_settings_invalid_url)
            editAiRequestUrl.requestFocus()
            return
        }
        val key = editAiApiKey.text.toString().trim()
        if (!ApiEndpoints.isValidApiKey(key)) {
            editAiApiKey.error = getString(R.string.ai_settings_invalid_key)
            editAiApiKey.requestFocus()
            return
        }
        val generation = ++requestGeneration
        modelCall?.cancel()
        loading = true
        textAiSettingsStatus.setText(R.string.ai_settings_models_loading)
        updateButtons()
        modelCall = modelClient.fetch(endpoints, key) { result ->
            activity?.runOnUiThread {
                // URL/key changes and leaving the screen invalidate every in-flight response.
                if (view !== root || generation != requestGeneration) return@runOnUiThread
                modelCall = null
                loading = false
                when (result) {
                    is ApiModelsResult.Success -> {
                        val selected = editAiModel.text.toString()
                        setModels(result.models, selected)
                        configureThinkingEffort(
                            editAiModel.text.toString(), effectiveRequestUrl(), selectedThinkingEffort
                        )
                        textAiSettingsStatus.text = getString(R.string.ai_settings_models_success, result.models.size)
                    }
                    is ApiModelsResult.Failure -> {
                        textAiSettingsStatus.text = when (result.reason) {
                            ApiModelsResult.Reason.AUTH -> getString(R.string.ai_settings_models_auth_error)
                            ApiModelsResult.Reason.UNSUPPORTED -> getString(R.string.ai_settings_models_unsupported)
                            ApiModelsResult.Reason.HTTP -> getString(R.string.ai_settings_models_http_error, result.statusCode)
                            ApiModelsResult.Reason.NETWORK -> getString(R.string.ai_settings_models_network_error)
                            ApiModelsResult.Reason.INVALID_RESPONSE -> getString(R.string.ai_settings_models_response_error)
                            ApiModelsResult.Reason.EMPTY -> getString(R.string.ai_settings_models_empty)
                        }
                    }
                }
                updateButtons()
            }
        }
    }

    private fun updateButtons() {
        buttonFetchModels.isEnabled = !loading
        buttonFetchModels.alpha = if (loading) 0.5f else 1f
        buttonFetchModels.setText(if (loading) R.string.ai_settings_models_loading else R.string.ai_settings_fetch_models)
        buttonSaveAiApiKey.isEnabled = !loading && editAiModel.text.toString() in models &&
            ApiEndpoints.from(editAiRequestUrl.text.toString()) != null &&
            ApiEndpoints.isValidApiKey(editAiApiKey.text.toString())
        buttonSaveAiApiKey.alpha = if (buttonSaveAiApiKey.isEnabled) 1f else 0.5f
        val thinkingEnabled = !loading && editAiModel.text.toString().isNotBlank() &&
            AiThinkingProfiles.supports(editAiModel.text.toString(), effectiveRequestUrl())
        layoutAiThinkingEffort.isEnabled = thinkingEnabled
        editAiThinkingEffort.isEnabled = thinkingEnabled
        if (!loading) {
            editAiThinkingEffort.setText(getString(thinkingLabelRes(selectedThinkingEffort)), false)
        }
    }

    private fun saveConfiguration() {
        val endpoints = ApiEndpoints.from(editAiRequestUrl.text.toString()) ?: return
        val model = editAiModel.text.toString()
        if (loading || model !in models || !ApiEndpoints.isValidApiKey(editAiApiKey.text.toString())) return
        val requestUrl = if (editAiRequestUrl.text.toString().trim() == savedRequestUrl) {
            savedRequestUrl
        } else {
            endpoints.chat.toString()
        }
        val effort = AiThinkingProfiles.normalize(model, requestUrl, selectedThinkingEffort)
        AiAssistantSettingsHelper.saveConfiguration(requireContext(), MiniMaxConfig(
            apiKey = editAiApiKey.text.toString(), model = model, requestUrl = requestUrl,
            thinkingEffort = effort
        ))
        Toast.makeText(requireContext(), R.string.toast_ai_api_key_saved, Toast.LENGTH_SHORT).show()
    }

    private fun showRecordAudit() {
        val entries = DatabaseHelper(requireContext()).use { AiRecordAuditStore(it.readableDatabase).recent() }
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        val content = entries.joinToString("\n\n") { entry ->
            val action = getString(when (entry.tool) {
                "create_record" -> R.string.ai_record_create
                "update_record" -> R.string.ai_record_update
                "delete_record" -> R.string.ai_record_delete
                "record_options" -> R.string.ai_record_options
                "context_settings" -> R.string.ai_context_command_audit_action
                else -> R.string.ai_record_query
            })
            val state = getString(when (entry.state) {
                "proposed" -> R.string.ai_record_audit_proposed
                "confirmed" -> R.string.ai_record_audit_confirmed
                "success" -> R.string.ai_record_audit_success
                "rejected" -> R.string.ai_record_audit_rejected
                "cancelled" -> R.string.ai_record_audit_cancelled
                "expired" -> R.string.ai_record_audit_expired
                else -> R.string.ai_record_audit_failed
            })
            "${format.format(java.util.Date(entry.createdAt))} · $action · $state" +
                entry.target?.let { "\n" + getString(R.string.ai_record_id, it) }.orEmpty()
        }.ifEmpty { getString(R.string.ai_record_audit_empty) }
        auditDialog?.dismiss()
        auditDialog = AppDialogs.alertBuilder(requireContext()).setTitle(R.string.ai_record_audit)
            .setMessage(content).setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(R.string.ai_record_audit_clear) { _, _ ->
                auditDialog = AppDialogs.confirm(
                    requireContext(),
                    getString(R.string.ai_record_audit_clear),
                    getString(R.string.ai_record_audit_clear_message),
                    getString(android.R.string.ok),
                    onConfirm = {
                        DatabaseHelper(requireContext()).use { AiRecordAuditStore(it.writableDatabase).clear() }
                    },
                    cancelLabel = getString(android.R.string.cancel),
                    dangerous = true
                ).also { it.show() }
            }.show()
    }

    override fun onDestroyView() {
        auditDialog?.dismiss()
        auditDialog = null
        requestGeneration++
        modelCall?.cancel()
        modelCall = null
        loading = false
        // Password inputs never enter saved view state; release unsaved credentials on exit.
        editAiApiKey.text.clear()
        super.onDestroyView()
    }
}
