package com.example.cardtally.ai

import com.example.cardtally.model.Asset
import com.example.cardtally.model.Category
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRecordLocalDirectoryBoundaryTest {
    @Test
    fun recordOptionsOnlyReturnsCurrentDirectoryChoicesAsOpaqueTokens() {
        val accountToken = 1_234_567_890_124L
        val categoryToken = 1_234_567_890_123L
        val directory = AiRecordLocalDirectory(
            categoriesByToken = mapOf(
                categoryToken to Category(id = 7L, name = "Lunch", type = 0, parentId = 3L)
            ),
            assetsByToken = mapOf(
                accountToken to Asset(id = 91L, name = "Bank 4111 2222 3333 4444", type = 1)
            ),
            categoryPaths = mapOf(7L to "Food / Lunch")
        )

        val result = directory.replaceOptionsWithTokens(
            JSONObject()
                .put(
                    "assets",
                    JSONArray()
                        .put(JSONObject().put("id", 91L).put("name", "local account"))
                        .put(JSONObject().put("id", 92L).put("name", "other ledger account"))
                )
                .put(
                    "categories",
                    JSONArray()
                        .put(JSONObject().put("id", 7L).put("path", "Food / Lunch"))
                        .put(JSONObject().put("id", 8L).put("path", "Other category"))
                )
                .put("has_more", false)
        )

        val accounts = result.getJSONArray("assets")
        val categories = result.getJSONArray("categories")
        assertEquals(1, accounts.length())
        assertEquals(accountToken, accounts.getJSONObject(0).getLong("id"))
        assertEquals("Bank [card number hidden]", accounts.getJSONObject(0).getString("name"))
        assertEquals(1, categories.length())
        assertEquals(categoryToken, categories.getJSONObject(0).getLong("id"))
        assertEquals("Food / Lunch", categories.getJSONObject(0).getString("path"))
        assertFalse(result.toString().contains("\"id\":91"))
        assertFalse(result.toString().contains("\"id\":92"))
        assertFalse(result.toString().contains("\"id\":8"))
        assertTrue(result.toString().contains(categoryToken.toString()))
    }
}
