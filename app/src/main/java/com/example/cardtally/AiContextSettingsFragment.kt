package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.cardtally.ai.AiContextPolicy
import com.example.cardtally.ai.AiContextSettings
import com.example.cardtally.ai.AiContextSettingsError
import com.example.cardtally.network.ApiEndpoints
import com.example.cardtally.network.ApiModelClient
import com.example.cardtally.network.ApiModelsResult
import com.example.cardtally.util.AiAssistantSettingsHelper
import okhttp3.Call

class AiContextSettingsFragment : Fragment() {
    private lateinit var editWindow: EditText
    private lateinit var editTrigger: EditText
    private lateinit var textHelper: TextView
    private lateinit var textService: TextView
    private lateinit var textFetchStatus: TextView
    private lateinit var buttonFetch: View
    private val modelClient = ApiModelClient()
    private var modelCall: Call? = null
    private var requestGeneration = 0L
    private var loading = false
    private var officialEndpoint = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_ai_context_settings, container, false)
        root.findViewById<TextView>(R.id.text_title).text = getString(R.string.ai_context_title)
        editWindow = root.findViewById(R.id.edit_ai_context_window)
        editTrigger = root.findViewById(R.id.edit_ai_context_trigger)
        textHelper = root.findViewById(R.id.text_ai_context_helper)
        textService = root.findViewById(R.id.text_ai_context_service)
        textFetchStatus = root.findViewById(R.id.text_ai_context_fetch_status)
        buttonFetch = root.findViewById(R.id.button_fetch_context_window)

        val settings = AiAssistantSettingsHelper.getContextSettings(requireContext())
        editWindow.setText(settings.windowTokens.toString())
        editTrigger.setText(settings.triggerPercent.toString())

        val saved = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        val endpoints = if (saved.isComplete()) ApiEndpoints.from(saved.requestUrl) else null
        officialEndpoint = endpoints != null && ApiEndpoints.isOfficialDeepSeek(endpoints)
        textService.text = when {
            endpoints == null -> getString(R.string.ai_context_fetch_need_config)
            officialEndpoint -> getString(R.string.ai_context_service_official) + "\n" +
                getString(R.string.ai_context_service_model, saved.model)
            else -> getString(R.string.ai_context_service_configured) + "\n" +
                getString(R.string.ai_context_service_model, saved.model)
        }
        buttonFetch.isEnabled = endpoints != null
        buttonFetch.alpha = if (endpoints != null) 1f else 0.5f

        root.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        root.findViewById<View>(R.id.button_fetch_context_window).setOnClickListener {
            fetchWindowFromConfiguredService(root)
        }
        root.findViewById<View>(R.id.button_save_ai_context).setOnClickListener {
            saveSettings()
        }
        editWindow.doAfterTextChanged { updateHelper() }
        editTrigger.doAfterTextChanged { updateHelper() }
        updateHelper()
        return root
    }

    private fun updateHelper() {
        val window = editWindow.text.toString().trim().toIntOrNull()
        val triggerPercent = editTrigger.text.toString().trim().toIntOrNull()
        val threshold = if (window != null && window > 0 && triggerPercent != null) {
            window.toLong() * triggerPercent / 100L
        } else null
        textHelper.text = getString(
            R.string.ai_context_helper,
            AiContextPolicy.OUTPUT_RESERVE_TOKENS,
            threshold?.toString() ?: "—"
        )
    }

    private fun saveSettings() {
        val window = editWindow.text.toString().trim().toIntOrNull()
        val trigger = editTrigger.text.toString().trim().toIntOrNull()
        if (window == null) {
            editWindow.error = getString(
                R.string.ai_context_error_window,
                AiContextPolicy.MIN_WINDOW_TOKENS, AiContextPolicy.MAX_WINDOW_TOKENS
            )
            return
        }
        if (trigger == null) {
            editTrigger.error = getString(
                R.string.ai_context_error_trigger,
                AiContextPolicy.MIN_TRIGGER_PERCENT, AiContextPolicy.MAX_TRIGGER_PERCENT
            )
            return
        }
        val normalized = AiContextSettings(window, trigger)
        when (AiContextPolicy.validate(normalized)) {
            AiContextSettingsError.WINDOW_RANGE -> {
                editWindow.error = getString(
                    R.string.ai_context_error_window,
                    AiContextPolicy.MIN_WINDOW_TOKENS, AiContextPolicy.MAX_WINDOW_TOKENS
                )
                return
            }
            AiContextSettingsError.TRIGGER_RANGE -> {
                editTrigger.error = getString(
                    R.string.ai_context_error_trigger,
                    AiContextPolicy.MIN_TRIGGER_PERCENT, AiContextPolicy.MAX_TRIGGER_PERCENT
                )
                return
            }
            null -> Unit
        }
        if (!AiAssistantSettingsHelper.saveContextSettings(requireContext(), normalized)) return
        editWindow.error = null
        editTrigger.error = null
        Toast.makeText(requireContext(), R.string.ai_context_saved, Toast.LENGTH_SHORT).show()
    }

    private fun fetchWindowFromConfiguredService(root: View) {
        if (loading) return
        val saved = AiAssistantSettingsHelper.getMiniMaxConfig(requireContext())
        val endpoints = if (saved.isComplete()) ApiEndpoints.from(saved.requestUrl) else null
        if (endpoints == null) {
            textFetchStatus.setText(R.string.ai_context_fetch_need_config)
            return
        }
        val generation = ++requestGeneration
        modelCall?.cancel()
        loading = true
        buttonFetch.isEnabled = false
        buttonFetch.alpha = 0.5f
        textFetchStatus.setText(R.string.ai_context_fetch_loading)
        modelCall = modelClient.fetch(
            endpoints, saved.apiKey,
            AiAssistantSettingsHelper.getAiRequestTimeouts(requireContext())
        ) { result ->
            activity?.runOnUiThread {
                if (view !== root || generation != requestGeneration) return@runOnUiThread
                modelCall = null
                loading = false
                buttonFetch.isEnabled = true
                buttonFetch.alpha = 1f
                when (result) {
                    is ApiModelsResult.Success -> {
                        val detail = result.detailFor(saved.model)
                        val window = detail?.contextWindowTokens
                        if (detail == null) {
                            textFetchStatus.setText(R.string.ai_context_fetch_model_missing)
                        } else if (window == null) {
                            textFetchStatus.setText(R.string.ai_context_fetch_missing)
                        } else {
                            editWindow.setText(window.toString())
                            editWindow.error = null
                            val serviceName = if (officialEndpoint) {
                                getString(R.string.ai_context_fetch_official_success, window)
                            } else {
                                getString(R.string.ai_context_fetch_service_success, window)
                            }
                            textFetchStatus.text = serviceName + "\n" +
                                getString(R.string.ai_context_fetch_max_output_note)
                        }
                    }
                    is ApiModelsResult.Failure -> {
                        textFetchStatus.setText(R.string.ai_context_fetch_failed)
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        requestGeneration++
        modelCall?.cancel()
        modelCall = null
        loading = false
        super.onDestroyView()
    }
}
