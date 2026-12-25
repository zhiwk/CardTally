package com.example.cardtally.util

import android.content.Context

/** Stores the optional asset defaults used when starting expense/income entries. */
object DefaultRecordAssetPreferences {
    private const val PREFS_NAME = "default_record_asset_prefs"
    private const val EXPENSE_ID = "default_expense_asset_id"
    private const val INCOME_ID = "default_income_asset_id"

    fun getExpenseAssetId(context: Context, ledgerId: Long = currentLedgerId(context)): Long? =
        get(context, EXPENSE_ID, ledgerId)

    fun getIncomeAssetId(context: Context, ledgerId: Long = currentLedgerId(context)): Long? =
        get(context, INCOME_ID, ledgerId)

    fun saveExpenseAssetId(context: Context, assetId: Long?, ledgerId: Long = currentLedgerId(context)) =
        save(context, EXPENSE_ID, assetId, ledgerId)

    fun saveIncomeAssetId(context: Context, assetId: Long?, ledgerId: Long = currentLedgerId(context)) =
        save(context, INCOME_ID, assetId, ledgerId)

    fun clearLedger(context: Context, ledgerId: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(scopedKey(EXPENSE_ID, ledgerId))
            .remove(scopedKey(INCOME_ID, ledgerId))
            .apply()
    }

    fun migrateLegacyDefaultToLedger(context: Context, ledgerId: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var changed = false
        listOf(EXPENSE_ID, INCOME_ID).forEach { key ->
            if (prefs.contains(key)) {
                if (!prefs.contains(scopedKey(key, ledgerId))) {
                    editor.putLong(scopedKey(key, ledgerId), prefs.getLong(key, 0L))
                }
                editor.remove(key)
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    fun referencingLedgerIds(context: Context, assetId: Long, forIncome: Boolean): Set<Long> {
        if (assetId <= 0L) return emptySet()
        val baseKey = if (forIncome) INCOME_ID else EXPENSE_ID
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val result = mutableSetOf<Long>()
        prefs.all.forEach { (key, value) ->
            if ((value as? Number)?.toLong() != assetId) return@forEach
            when {
                key == baseKey -> result += currentLedgerId(context)
                key.startsWith("ledger_") && key.endsWith("_$baseKey") -> {
                    key.removePrefix("ledger_").removeSuffix("_$baseKey")
                        .toLongOrNull()?.takeIf { it > 0L }?.let(result::add)
                }
            }
        }
        return result
    }

    private fun get(context: Context, key: String, ledgerId: Long): Long? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val scopedKey = scopedKey(key, ledgerId)
        if (!prefs.contains(scopedKey) && ledgerId == currentLedgerId(context)) {
            // One-time compatibility: move the old process-wide default only into the active
            // ledger. Other ledgers never inherit that legacy preference implicitly.
            migrateLegacyDefaultToLedger(context, ledgerId)
        }
        return prefs.getLong(scopedKey, 0L).takeIf { it > 0L }
    }

    private fun save(context: Context, key: String, assetId: Long?, ledgerId: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(scopedKey(key, ledgerId), assetId ?: 0L)
            .apply()
    }

    private fun scopedKey(key: String, ledgerId: Long) = "ledger_${ledgerId}_$key"

    private fun currentLedgerId(context: Context): Long =
        LedgerSession.getCurrentId(context) ?: 1L
}
