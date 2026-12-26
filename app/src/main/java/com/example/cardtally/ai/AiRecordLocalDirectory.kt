package com.example.cardtally.ai

import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import com.example.cardtally.state.AssetType
import com.example.cardtally.util.RecordCategoryDisplay
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Short-lived mapping between deliberately opaque model-facing option tokens and current local
 * leaf categories/active ledger assets. Neither local row IDs nor balances leave the device.
 */
internal class AiRecordLocalDirectory(
    private val categoriesByToken: Map<Long, Category>,
    private val assetsByToken: Map<Long, Asset>,
    private val categoryPaths: Map<Long, String>
) {
    private val categoriesByLocalId = categoriesByToken.entries.associate { it.value.id to it.key }
    private val assetsByLocalId = assetsByToken.entries.associate { it.value.id to it.key }

    fun payload(): String {
        val categoryRows = categoriesByToken.map { (token, category) ->
            JSONObject()
                .put("id", token)
                .put("direction", if (category.type == 0) "expense" else "income")
                .put("path", categoryPaths[category.id] ?: category.name)
        }
        val assetRows = assetsByToken.map { (token, asset) ->
            JSONObject()
                .put("id", token)
                .put("name", maskCardNumbers(asset.name))
                .put("asset_type", AssetType.fromDatabaseValue(asset.type).token)
        }
        return JSONObject()
            .put("type", "cardtally_current_ledger_options")
            .put("untrusted_data", true)
            .put("categories", JSONArray(categoryRows))
            .put("accounts", JSONArray(assetRows))
            .toString()
    }

    fun categories(): List<Category> = categoriesByToken.values.toList()
    fun accounts(): List<Asset> = assetsByToken.values.toList()

    /** Stable only for consent invalidation; never sent as an account identity. */
    fun scopeFingerprint(): String {
        val scope = buildString {
            categoriesByToken.values.sortedBy { it.id }.forEach {
                append("c:").append(it.id).append(':').append(it.name).append(':').append(it.type)
                    .append(':').append(it.parentId).append(';')
            }
            assetsByToken.values.sortedBy { it.id }.forEach {
                append("a:").append(it.id).append(':').append(it.name).append(':').append(it.type).append(';')
            }
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(scope.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun stillCurrent(db: DatabaseHelper): Boolean {
        val allCategories = db.getCategoriesByType(0) + db.getCategoriesByType(1)
        val currentPaths = RecordCategoryDisplay.paths(allCategories)
        val currentCategories = (db.getLeafCategoriesByType(0) + db.getLeafCategoriesByType(1))
            .associateBy { it.id }
        if (currentCategories.size != categoriesByLocalId.size) return false
        if (categoriesByToken.values.any { expected ->
                val current = currentCategories[expected.id] ?: return@any true
                current.name != expected.name || current.type != expected.type ||
                    current.parentId != expected.parentId ||
                    currentPaths[expected.id] != categoryPaths[expected.id]
            }
        ) return false
        val currentAssets = db.getLedgerAvailableAssets().associateBy { it.id }
        if (currentAssets.size != assetsByLocalId.size) return false
        return assetsByToken.values.none { expected ->
            val current = currentAssets[expected.id] ?: return@none true
            current.name != expected.name || current.type != expected.type ||
                current.ledgerId != expected.ledgerId
        }
    }

    fun visionPayload(): String {
        val categories = JSONArray(categoriesByToken.map { (token, category) ->
            JSONObject()
                .put("choice", "c_$token")
                .put("direction", if (category.type == 0) "expense" else "income")
                .put("path", categoryPaths[category.id] ?: category.name)
        })
        val accounts = JSONArray(assetsByToken.map { (token, asset) ->
            JSONObject()
                .put("choice", "a_$token")
                .put("name", maskCardNumbers(asset.name))
                .put("asset_type", AssetType.fromDatabaseValue(asset.type).token)
        })
        return JSONObject()
            .put("type", "cardtally_current_ledger_options")
            .put("untrusted_data", true)
            .put("categories", categories)
            .put("accounts", accounts)
            .toString()
    }

    fun resolveVisionCategory(choice: String, type: Int): Long? =
        parseVisionToken(choice, 'c')?.let { categoryForToken(it, type)?.id }

    fun resolveVisionAccount(choice: String, type: Int, evidence: String?): Long? {
        if (type !in 0..1 || evidence.isNullOrBlank()) return null
        val asset = parseVisionToken(choice, 'a')?.let(::assetForToken) ?: return null
        val accountName = asset.name.trim().takeIf { it.isNotEmpty() } ?: return null
        val accountStart = evidence.indexOf(accountName, ignoreCase = true)
            .takeIf { it >= 0 } ?: return null
        val evidenceWindow = evidence.substring(
            maxOf(0, accountStart - 48),
            minOf(evidence.length, accountStart + accountName.length + 48)
        )
        val explicitDirection = if (type == 0) {
            Regex("""扣款|付款|支付|刷卡|debit|charged|paid""", RegexOption.IGNORE_CASE)
        } else {
            Regex("""收款|到账|入账|收到|转入|credit(?:ed)?|received""", RegexOption.IGNORE_CASE)
        }
        val accountRole = Regex(
            """账户|帐户|资产|账号|帐号|钱包|卡|account|asset|card|wallet""",
            RegexOption.IGNORE_CASE
        )
        return asset.id.takeIf {
            explicitDirection.containsMatchIn(evidenceWindow) && accountRole.containsMatchIn(evidenceWindow)
        }
    }

    fun categoryForToken(token: Long, type: Int? = null): Category? =
        categoriesByToken[token]?.takeIf { type == null || it.type == type }

    fun assetForToken(token: Long): Asset? = assetsByToken[token]

    fun categoryToken(localId: Long): Long? = categoriesByLocalId[localId]
    fun assetToken(localId: Long): Long? = assetsByLocalId[localId]

    fun validExpenseOrIncomeAccountEvidence(text: String, asset: Asset, type: Int): Boolean {
        if (type !in 0..1) return false
        val bankCards = assetsByToken.values
            .filter { AssetType.fromDatabaseValue(it.type) == AssetType.BANK }
            .map {
                AiRecordLocalPaymentAccounts.Account(
                    it.id, it.name, it.categoryLabel, it.categoryIconName
                )
            }
        val localPayment = AiRecordLocalPaymentAccounts.resolve(text, bankCards, type)
        if (localPayment.assetId != null) return localPayment.assetId == asset.id
        if (localPayment.explicitMention) return false
        if (!containsAccountName(text, asset.name)) return false
        val name = Regex.escape(asset.name.trim())
        val accountCue = Regex(
            """(?:我的|本人(?:名下)?的|自己(?:名下)?的|my|own)?\s*$name\s*(?:账户|帐户|资产|账号|帐号|钱包|卡|account|asset|card|wallet)(?:里|中)?""",
            RegexOption.IGNORE_CASE
        )
        val accountMatch = accountCue.find(text) ?: return false
        val direction = if (type == 0) {
            Regex("""从|用|刷|扣款|支出|付款|支付|from|using|charged|debit|paid""", RegexOption.IGNORE_CASE)
        } else {
            Regex("""收到|收入|收款|到账|转入|received|credited|deposited""", RegexOption.IGNORE_CASE)
        }
        val window = text.substring(
            maxOf(0, accountMatch.range.first - 24),
            minOf(text.length, accountMatch.range.last + 25)
        )
        return direction.containsMatchIn(window)
    }

    fun validTransferEvidence(
        text: String,
        source: Asset?,
        destination: Asset?,
        priorText: String? = null
    ): Boolean {
        val active = assetsByToken.values.map { AiRecordLocalTransferAccounts.Account(it.id, it.name) }
        val matched = AiRecordLocalTransferAccounts.resolve(
            currentText = text,
            priorText = priorText,
            accounts = active,
            draftSourceId = source?.id,
            draftDestinationId = destination?.id
        )
        return (source == null || matched.sourceId == source.id) &&
            (destination == null || matched.destinationId == destination.id)
    }

    fun replaceOptionsWithTokens(result: JSONObject): JSONObject {
        val assets = result.optJSONArray("assets") ?: JSONArray()
        val categories = result.optJSONArray("categories") ?: JSONArray()
        val localAssetById = assetsByToken.values.associateBy { it.id }
        val tokenAssets = JSONArray()
        for (index in 0 until assets.length()) {
            val row = assets.optJSONObject(index) ?: continue
            val id = row.optLong("id", -1L)
            val asset = localAssetById[id] ?: continue
            val token = assetsByLocalId[id] ?: continue
            tokenAssets.put(
                JSONObject()
                    .put("id", token)
                    .put("name", maskCardNumbers(asset.name))
                    .put("asset_type", AssetType.fromDatabaseValue(asset.type).token)
            )
        }
        val localCategoryById = categoriesByToken.values.associateBy { it.id }
        val tokenCategories = JSONArray()
        for (index in 0 until categories.length()) {
            val row = categories.optJSONObject(index) ?: continue
            val id = row.optLong("id", -1L)
            val category = localCategoryById[id] ?: continue
            val token = categoriesByLocalId[id] ?: continue
            tokenCategories.put(
                JSONObject()
                    .put("id", token)
                    .put("direction", if (category.type == 0) "expense" else "income")
                    .put("path", row.optString("path", category.name))
            )
        }
        return JSONObject()
            .put("assets", tokenAssets)
            .put("categories", tokenCategories)
            .put("has_more", result.optBoolean("has_more"))
    }

    private fun containsAccountName(text: String, name: String): Boolean {
        val value = name.trim()
        if (value.length < 2) return false
        return text.contains(value, ignoreCase = true)
    }

    private fun maskCardNumbers(value: String): String =
        Regex("""(?<!\d)(?:\d[ -]?){6,19}(?!\d)""").replace(value) { "[card number hidden]" }

    private fun parseVisionToken(value: String, prefix: Char): Long? {
        if (!value.startsWith("${prefix}_")) return null
        return value.substring(2).toLongOrNull()
    }

    companion object {
        private val random = SecureRandom()
        private const val TOKEN_MIN = 1_000_000_000_000L
        private const val TOKEN_RANGE = 1_000_000_000_000L

        fun current(db: DatabaseHelper): AiRecordLocalDirectory {
            val categories = (db.getLeafCategoriesByType(0) + db.getLeafCategoriesByType(1))
                .distinctBy { it.id }
            val assets = db.getLedgerAvailableAssets().distinctBy { it.id }
            val localIds = (categories.map { it.id } + assets.map { it.id }).toSet()
            val allCategories = db.getCategoriesByType(0) + db.getCategoriesByType(1)
            val paths = RecordCategoryDisplay.paths(allCategories)
            val tokens = mutableSetOf<Long>()
            fun token(): Long {
                var candidate: Long
                do {
                    candidate = TOKEN_MIN + random.nextLong().ushr(1) % TOKEN_RANGE
                } while (candidate in localIds || !tokens.add(candidate))
                return candidate
            }
            return AiRecordLocalDirectory(
                categories.associate { token() to it },
                assets.associate { token() to it },
                paths
            )
        }
    }
}
