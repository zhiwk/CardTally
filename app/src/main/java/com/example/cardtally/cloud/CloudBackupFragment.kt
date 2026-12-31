package com.example.cardtally.cloud

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.example.cardtally.R
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.backupPreviewText
import com.example.cardtally.util.cloudRestoreText
import com.example.cardtally.util.postCommitRestoreText
import com.google.android.material.button.MaterialButton
import java.text.DateFormat
import java.util.Date

class CloudBackupFragment : Fragment(R.layout.fragment_cloud_backup) {
    private lateinit var model: CloudBackupViewModel
    private var binding: View? = null
    private var dialog: AlertDialog? = null
    private val fields = listOf(R.id.cloud_endpoint, R.id.cloud_user, R.id.cloud_secret,
        R.id.cloud_prefix, R.id.cloud_password, R.id.cloud_keep)
    private val qr = WebDavQrController(this, ::qrConnection, ::applyQrConnection)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding = view
        model = ViewModelProvider(this)[CloudBackupViewModel::class.java]
        view.findViewById<TextView>(R.id.text_title).setText(R.string.cloud_title)
        view.findViewById<View>(R.id.btn_back).setOnClickListener { parentFragmentManager.popBackStack() }
        if (savedInstanceState == null) loadConfig()
        else stopUnsupportedTarget()
        view.findViewById<CheckBox>(R.id.cloud_auto).setOnCheckedChangeListener { _, checked ->
            if (checked) view.findViewById<CheckBox>(R.id.cloud_remember).isChecked = true
        }
        view.findViewById<CheckBox>(R.id.cloud_remember).setOnCheckedChangeListener { _, checked ->
            if (!checked) view.findViewById<CheckBox>(R.id.cloud_auto).isChecked = false
        }
        view.findViewById<View>(R.id.cloud_save).setOnClickListener {
            val config = config() ?: return@setOnClickListener
            dialog = AppDialogs.confirm(requireContext(), getString(R.string.cloud_title),
                getString(R.string.cloud_save_consent), getString(R.string.cloud_save), {
                    try {
                        CloudSettings.save(requireContext(), config.copy(password = if (view.findViewById<CheckBox>(R.id.cloud_remember).isChecked) config.password else ""))
                        stopUnsupportedTarget()
                        toast(R.string.cloud_saved)
                    } catch (_: Exception) { toast(R.string.cloud_config_failed) }
                }, getString(android.R.string.cancel)).also { it.show() }
        }
        view.findViewById<View>(R.id.cloud_test).setOnClickListener { run("test") }
        view.findViewById<View>(R.id.cloud_list).setOnClickListener { run("list") }
        view.findViewById<View>(R.id.cloud_backup).setOnClickListener {
            consentNetwork { run("backup") }
        }
        view.findViewById<View>(R.id.cloud_cancel).setOnClickListener { model.cancel() }
        view.findViewById<View>(R.id.cloud_disconnect).setOnClickListener {
            dialog = AppDialogs.confirm(requireContext(), getString(R.string.cloud_title),
                getString(R.string.cloud_disconnect_hint), getString(R.string.cloud_disconnect), {
                    try { CloudSettings.disconnect(requireContext()); loadConfig(); toast(R.string.cloud_disconnected) }
                    catch (_: Exception) { toast(R.string.cloud_config_failed) }
                }, getString(android.R.string.cancel), dangerous = true).also { it.show() }
        }
        qr.bind(view)
        model.state.observe(viewLifecycleOwner) { ui -> render(ui) }
        val prefs = requireContext().getSharedPreferences("cloud_internal", android.content.Context.MODE_PRIVATE)
        val stamp = prefs.getLong("status_time", 0)
        if (stamp > 0) view.findViewById<TextView>(R.id.cloud_last).text = getString(R.string.cloud_last_value,
            DateFormat.getDateTimeInstance().format(Date(stamp)), message(prefs.getString("status", "idle").orEmpty()))
    }
    private fun stopUnsupportedTarget() {
        try {
            val unsupported = CloudSettings.unsupportedActive(CloudSettings.read(requireContext()))
            if (unsupported) CloudSettings.schedule(requireContext(), false)
            binding?.findViewById<View>(R.id.cloud_unsupported_notice)?.visibility = if (unsupported) View.VISIBLE else View.GONE
        } catch (_: Exception) { toast(R.string.cloud_config_failed) }
    }
    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        // Old versions could have saved non-DAV endpoint/user fields in the view hierarchy.
        if (savedInstanceState != null && savedInstanceState.getString("cloud_form_provider") != "webdav") loadConfig()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("cloud_form_provider", "webdav")
    }
    private fun loadConfig() {
        val view = binding ?: return
        try {
            val all = CloudSettings.read(requireContext())
            stopUnsupportedTarget()
            val config = all.optJSONObject("webdav")?.let(CloudConfig::from)
            fun value(id: Int, text: String) { view.findViewById<EditText>(id).setText(text) }
            value(R.id.cloud_endpoint, config?.endpoint.orEmpty()); value(R.id.cloud_user, config?.user.orEmpty())
            value(R.id.cloud_secret, config?.secret.orEmpty()); value(R.id.cloud_prefix, config?.prefix ?: "cardtally")
            value(R.id.cloud_password, config?.password.orEmpty())
            value(R.id.cloud_keep, (config?.keep ?: 15).toString())
            view.findViewById<CheckBox>(R.id.cloud_remember).isChecked = config == null || config.password.isNotEmpty()
            view.findViewById<CheckBox>(R.id.cloud_auto).isChecked = !CloudSettings.unsupportedActive(all) &&
                (config == null || (config.automatic && all.optString("active") == "webdav"))
        } catch (_: Exception) { toast(R.string.cloud_config_failed) }
    }
    private fun qrConnection(includeBackupPassword: Boolean): WebDavQrConnection? {
        val view = binding ?: return null
        fun field(id: Int) = view.findViewById<EditText>(id)
        fun text(id: Int) = field(id).text.toString()
        fields.forEach { field(it).error = null }
        fun reject(id: Int, message: Int): WebDavQrConnection? {
            field(id).error = getString(message)
            field(id).requestFocus()
            return null
        }
        val endpoint = text(R.id.cloud_endpoint).trim()
        if (!CloudConnectionRules.validEndpoint(endpoint))
            return reject(R.id.cloud_endpoint, R.string.cloud_endpoint_error)
        if (text(R.id.cloud_user).isBlank()) return reject(R.id.cloud_user, R.string.cloud_required_error)
        if (text(R.id.cloud_secret).isBlank()) return reject(R.id.cloud_secret, R.string.cloud_required_error)
        val prefix = text(R.id.cloud_prefix).trim()
        if (!CloudConnectionRules.validPrefix(prefix))
            return reject(R.id.cloud_prefix, R.string.cloud_prefix_error)
        val password = if (includeBackupPassword) text(R.id.cloud_password) else null
        if (password != null && password.length < 8) return reject(R.id.cloud_password, R.string.cloud_password_error)
        return WebDavQrConnection(endpoint, text(R.id.cloud_user).trim(), text(R.id.cloud_secret), prefix, password)
    }
    private fun config(): CloudConfig? {
        val view = binding ?: return null
        val connection = qrConnection(includeBackupPassword = true) ?: return null
        val keepField = view.findViewById<EditText>(R.id.cloud_keep)
        val keep = keepField.text.toString().toIntOrNull()
        if (keep == null || keep !in 1..365) {
            keepField.error = getString(R.string.cloud_keep_error)
            keepField.requestFocus()
            return null
        }
        val config = CloudConfig(connection.endpoint, connection.user, connection.secret, connection.prefix,
            requireNotNull(connection.backupPassword),
            view.findViewById<CheckBox>(R.id.cloud_auto).isChecked, keep)
        return try {
            CloudStore(config).cancel() // Validate locally; do not send credentials or perform a request.
            config
        } catch (_: IllegalArgumentException) { toast(R.string.cloud_invalid); null }
    }
    private fun applyQrConnection(connection: WebDavQrConnection) {
        val view = binding ?: return
        if (model.state.value?.busy == true) return
        fields.forEach { view.findViewById<EditText>(it).error = null }
        fun value(id: Int, text: String) { view.findViewById<EditText>(id).setText(text) }
        value(R.id.cloud_endpoint, connection.endpoint)
        value(R.id.cloud_user, connection.user)
        value(R.id.cloud_secret, connection.secret)
        value(R.id.cloud_prefix, connection.prefix)
        // Never pair the imported account with the old form's encryption password.
        value(R.id.cloud_password, connection.backupPassword.orEmpty())
        view.findViewById<CheckBox>(R.id.cloud_auto).isChecked = false
        view.findViewById<CheckBox>(R.id.cloud_remember).isChecked = false
        // Discard old connection results/previews, not the persisted connection or its jobs.
        model.dismissPreview()
        view.findViewById<TextView>(R.id.cloud_usage).text = ""
        toast(R.string.cloud_qr_imported)
    }
    private fun run(action: String, snapshot: CloudSnapshot? = null, balances: Boolean = false) {
        val config = config() ?: return
        model.start(requireContext(), config, action, snapshot, balances)
    }
    private fun consentNetwork(action: () -> Unit) {
        if (CloudNetwork.isWifi(requireContext())) action()
        else dialog = AppDialogs.alertBuilder(requireContext()).setMessage(R.string.cloud_mobile_consent)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ -> action() }.show()
    }
    private fun message(code: String): String = getString(when (code) {
        "idle" -> R.string.cloud_idle; "test", "backup", "list", "preview", "restore", "delete", "prepare" -> R.string.cloud_working
        "transfer" -> R.string.cloud_transferring; "estimate" -> R.string.cloud_estimate
        "success_cleanup" -> R.string.cloud_success_cleanup
        "tested" -> R.string.cloud_tested; "success" -> R.string.cloud_success; "unchanged" -> R.string.cloud_unchanged
        "listed" -> R.string.cloud_listed; "restored" -> R.string.cloud_restored; "deleted" -> R.string.cloud_deleted
        "cancelled" -> R.string.cloud_cancelled; "waiting_wifi" -> R.string.cloud_waiting_wifi
        "integrity" -> R.string.cloud_integrity
        "invalid" -> R.string.cloud_invalid
        "vault_password" -> R.string.cloud_vault_password
        "remote_format" -> R.string.cloud_remote_format
        "compatibility" -> R.string.cloud_compatibility
        "create_protection" -> R.string.cloud_create_protection
        "not_found" -> R.string.cloud_not_found
        "path_conflict" -> R.string.cloud_path_conflict
        "rate_limited" -> R.string.cloud_rate_limited
        "redirect" -> R.string.cloud_redirect; "auth" -> R.string.cloud_auth
        "balance_conflict" -> R.string.cloud_balance_conflict; "preview_ready" -> R.string.cloud_preview
        "record_balance_conflict" -> R.string.backup_record_balance_conflict
        "preferences_pending" -> R.string.backup_restore_preferences_pending
        "restore_partial" -> R.string.cloud_restore_partial
        "preview_changed" -> R.string.backup_preview_changed
        else -> R.string.cloud_failed
    })
    private fun render(ui: CloudBackupViewModel.Ui) {
        val view = binding ?: return
        qr.setCloudBusy(ui.busy)
        val httpDetail = ui.httpStatus?.let { "\n" + getString(R.string.cloud_http_detail, ui.httpMethod, it) }.orEmpty()
        val restoreWarning = if (ui.message == "restore_partial") {
            ui.preview?.let { "\n" + requireContext().postCommitRestoreText(it) }.orEmpty()
        } else ""
        val info = message(ui.message) + restoreWarning + httpDetail +
            if (ui.bytes > 0 || ui.expected > 0) "\n" + getString(R.string.cloud_transfer_value, ui.bytes / 1048576.0, ui.expected / 1048576.0) else ""
        view.findViewById<TextView>(R.id.cloud_status).text = info
        view.findViewById<View>(R.id.cloud_progress).visibility = if (ui.busy) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.cloud_cancel).visibility = if (ui.busy && ui.message != "restore") View.VISIBLE else View.GONE
        fields.forEach { view.findViewById<View>(it).isEnabled = !ui.busy }
        listOf(R.id.cloud_remember, R.id.cloud_auto,
            R.id.cloud_save, R.id.cloud_test, R.id.cloud_backup, R.id.cloud_list, R.id.cloud_disconnect).forEach {
            view.findViewById<View>(it).isEnabled = !ui.busy
        }
        val list = view.findViewById<LinearLayout>(R.id.cloud_snapshots)
        if (ui.busy) { list.visibility = View.GONE; return }
        list.visibility = View.VISIBLE
        list.removeAllViews()
        ui.listing?.let { listing ->
            list.removeAllViews()
            view.findViewById<TextView>(R.id.cloud_usage).text = getString(R.string.cloud_usage_value, listing.bytes / 1048576.0)
            listing.snapshots.forEach { snapshot ->
                val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (16 * resources.displayMetrics.density).toInt()) }
                row.addView(TextView(requireContext()).apply { text = DateFormat.getDateTimeInstance().format(Date(snapshot.date)) +
                    " · " + getString(if (snapshot.automatic) R.string.cloud_automatic else R.string.cloud_manual) + " · " + snapshot.device.take(8) })
                val buttons = LinearLayout(requireContext())
                buttons.addView(MaterialButton(requireContext()).apply { setText(R.string.cloud_restore); minHeight = (48 * resources.displayMetrics.density).toInt()
                    setOnClickListener { consentNetwork { run("preview", snapshot) } } }, LinearLayout.LayoutParams(0, -2, 1f))
                buttons.addView(MaterialButton(requireContext()).apply { setText(R.string.cloud_delete)
                    setOnClickListener {
                        dialog = AppDialogs.confirm(requireContext(), getString(R.string.cloud_delete),
                            getString(R.string.cloud_delete_hint), getString(R.string.cloud_delete),
                            { run("delete", snapshot) }, getString(android.R.string.cancel), dangerous = true).also { it.show() }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(buttons); list.addView(row)
            }
        }
        // Preview remains an explicit inline action, so recreation never reopens a confirmation or writes data.
        if (ui.message == "preview_ready" && ui.snapshot != null && ui.preview != null) {
            list.removeAllViews()
            val result = ui.preview
            list.addView(TextView(requireContext()).apply { text = context.backupPreviewText(result) })
            list.addView(MaterialButton(requireContext()).apply { setText(R.string.cloud_confirm_restore)
                setOnClickListener { dialog = AppDialogs.alertBuilder(requireContext()).setMessage(context.cloudRestoreText(result))
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.cloud_confirm_restore) { _, _ ->
                        config()?.let { model.start(requireContext(), it, "restore", ui.snapshot, approval = result.approval) }
                    }.show() } })
            list.addView(MaterialButton(requireContext()).apply { setText(android.R.string.cancel); setOnClickListener { model.dismissPreview(); list.removeAllViews() } })
        } else if (ui.message == "balance_conflict" && ui.snapshot != null) {
            list.removeAllViews()
            list.addView(MaterialButton(requireContext()).apply { setText(R.string.settings_backup_use_backup_balance)
                setOnClickListener { dialog = AppDialogs.alertBuilder(requireContext()).setMessage(R.string.settings_backup_asset_conflict_choice)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                        consentNetwork { run("preview", ui.snapshot, true) }
                    }.show() } })
        }
    }
    private fun toast(id: Int) { context?.let { Toast.makeText(it, id, Toast.LENGTH_LONG).show() } }
    override fun onDestroyView() {
        qr.destroyView()
        dialog?.dismiss(); dialog = null; binding = null
        super.onDestroyView()
    }
}
