package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.cardtally.ai.AiAssistantPrompt
import com.example.cardtally.util.AiAssistantSettingsHelper

class AiAssistantPromptFragment : Fragment() {
    private lateinit var editPrompt: EditText
    private lateinit var textHelper: TextView

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_ai_assistant_prompt, container, false)
        root.findViewById<TextView>(R.id.text_title).text = getString(R.string.ai_prompt_title)
        editPrompt = root.findViewById(R.id.edit_ai_prompt)
        textHelper = root.findViewById(R.id.text_ai_prompt_helper)
        textHelper.text = getString(R.string.ai_prompt_helper, AiAssistantPrompt.MAX_PROMPT_CHARS)

        val savedCustom = AiAssistantSettingsHelper.getCustomAssistantPrompt(requireContext())
        editPrompt.setText(savedCustom.ifBlank { AiAssistantPrompt.DEFAULT_PROMPT })

        root.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        root.findViewById<View>(R.id.button_save_ai_prompt).setOnClickListener {
            savePrompt()
        }
        root.findViewById<View>(R.id.button_reset_ai_prompt).setOnClickListener {
            AiAssistantSettingsHelper.resetAssistantPrompt(requireContext())
            editPrompt.error = null
            editPrompt.setText(AiAssistantPrompt.DEFAULT_PROMPT)
            editPrompt.setSelection(editPrompt.text.length)
            Toast.makeText(requireContext(), R.string.ai_prompt_reset_toast, Toast.LENGTH_SHORT).show()
        }
        return root
    }

    private fun savePrompt() {
        val raw = editPrompt.text.toString()
        if (raw.isBlank()) {
            editPrompt.error = getString(R.string.ai_prompt_empty_error)
            return
        }
        val normalized = AiAssistantPrompt.normalizeForSave(raw)
        if (normalized == null) {
            editPrompt.error = getString(R.string.ai_prompt_too_long_error, AiAssistantPrompt.MAX_PROMPT_CHARS)
            return
        }
        editPrompt.error = null
        AiAssistantSettingsHelper.saveAssistantPrompt(requireContext(), normalized)
        Toast.makeText(requireContext(), R.string.ai_prompt_saved, Toast.LENGTH_SHORT).show()
    }
}
