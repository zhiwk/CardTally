package com.example.cardtally

import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.util.AppDialogs
import com.example.cardtally.util.Money

/** Native confirmation for the explicit balance-adjustment history event. */
internal object AssetBalanceAdjustmentDialog {
    fun show(
        context: Context,
        database: DatabaseHelper,
        assetId: Long,
        currentBalance: Double,
        onUpdated: (Double) -> Unit
    ) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
            setText(Money.formatYuan(currentBalance))
            setSelection(text.length)
            contentDescription = context.getString(R.string.asset_balance_adjust_input)
            setPadding(
                (20 * resources.displayMetrics.density).toInt(),
                (12 * resources.displayMetrics.density).toInt(),
                (20 * resources.displayMetrics.density).toInt(),
                (12 * resources.displayMetrics.density).toInt()
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val dialog = AppDialogs.alertBuilder(context)
            .setTitle(R.string.asset_balance_adjust_title)
            .setMessage(R.string.asset_balance_adjust_message)
            .setView(input)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.asset_balance_adjust_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val minor = Money.evaluateYuanExpression(
                    input.text.toString().trim(),
                    allowNegative = true
                )
                if (minor == null) {
                    Toast.makeText(context, R.string.asset_balance_adjust_invalid, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val newBalance = Money.toMajorDouble(minor)
                if (database.adjustAssetBalance(assetId, newBalance)) {
                    Toast.makeText(context, R.string.asset_balance_adjust_success, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onUpdated(newBalance)
                } else {
                    Toast.makeText(context, R.string.asset_balance_adjust_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }
}
