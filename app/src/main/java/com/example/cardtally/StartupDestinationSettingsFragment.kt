package com.example.cardtally

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.cardtally.util.AiAssistantSettingsHelper
import com.example.cardtally.util.StartupDestination
import com.example.cardtally.util.StartupDestinationPreferences

/** Single-choice startup page; AI is selectable only while the AI entry is enabled. */
class StartupDestinationSettingsFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.fragment_startup_destination_settings, container, false)
        com.example.cardtally.util.SettingsRowLayout.bindChoices(
            view,
            R.id.row_startup_destination_ledger,
            R.id.row_startup_destination_add_record,
            R.id.row_startup_destination_agent
        )
        view.findViewById<TextView>(R.id.text_title).text =
            getString(R.string.settings_startup_destination)

        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        view.findViewById<View>(R.id.row_startup_destination_ledger).setOnClickListener {
            selectDestination(StartupDestination.LEDGER)
        }
        view.findViewById<View>(R.id.row_startup_destination_add_record).setOnClickListener {
            selectDestination(StartupDestination.ADD_RECORD)
        }
        view.findViewById<View>(R.id.row_startup_destination_agent).setOnClickListener {
            if (AiAssistantSettingsHelper.getAiAssistantEnabled(requireContext())) {
                selectDestination(StartupDestination.AGENT)
            }
        }
        bindSelection(view)
        return view
    }

    override fun onResume() {
        super.onResume()
        view?.let(::bindSelection)
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        // Framework restoration can restore a stale radio after configuration changes or AI toggle.
        view?.let(::bindSelection)
    }

    private fun selectDestination(destination: StartupDestination) {
        StartupDestinationPreferences.save(requireContext(), destination)
        view?.let(::bindSelection)
    }

    private fun bindSelection(root: View) {
        val context = requireContext()
        val current = StartupDestinationPreferences.get(context)
        val aiEnabled = AiAssistantSettingsHelper.getAiAssistantEnabled(context)
        root.findViewById<RadioButton>(R.id.radio_startup_destination_ledger).isChecked =
            current == StartupDestination.LEDGER
        root.findViewById<RadioButton>(R.id.radio_startup_destination_add_record).isChecked =
            current == StartupDestination.ADD_RECORD
        root.findViewById<RadioButton>(R.id.radio_startup_destination_agent).isChecked =
            current == StartupDestination.AGENT && aiEnabled

        val agentRow = root.findViewById<View>(R.id.row_startup_destination_agent)
        val agentRadio = root.findViewById<RadioButton>(R.id.radio_startup_destination_agent)
        val agentDesc = root.findViewById<TextView>(R.id.text_startup_destination_agent_desc)
        agentRow.isEnabled = aiEnabled
        agentRow.isClickable = aiEnabled
        agentRow.isFocusable = aiEnabled
        agentRadio.isEnabled = aiEnabled
        agentRow.alpha = if (aiEnabled) 1f else 0.4f
        agentDesc.setText(
            if (aiEnabled) R.string.startup_destination_agent_desc
            else R.string.startup_destination_agent_disabled
        )
    }
}
