package com.example.cardtally.network

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiModelCatalogTest {
    @Test
    fun response_keepsModelIdsInServerOrderAndRemovesDuplicates() {
        val body = """{"data":[{"id":"model-b"},{"id":"model-a"},{"id":"model-b"},{"id":null},{"id":42},{"id":" "}]}"""
        assertEquals(listOf("model-b", "model-a"), ApiModelCatalog.parse(body))
    }

    @Test
    fun emptyCatalog_hasNoFallbackModel() {
        assertEquals(emptyList<String>(), ApiModelCatalog.parse("""{"data":[]}"""))
    }

    @Test
    fun optionalWindowAndOutputMetadata_areParsedOnlyWhenPositiveAndReasonable() {
        val body = """{"data":[
            {"id":"model-a","context_window":128000,"max_output_tokens":8192},
            {"id":"model-b","context_window":0,"max_output_tokens":-1},
            {"id":"model-c","context_window":"128000","max_output_tokens":1.5},
            {"id":"model-d","context_window":128000.0,"max_output_tokens":4096}
        ]}"""
        val parsed = ApiModelCatalog.parseModels(body)
        assertEquals(listOf("model-a", "model-b", "model-c", "model-d"), parsed.map { it.id })
        assertEquals(128000, parsed[0].contextWindowTokens)
        assertEquals(8192, parsed[0].maxOutputTokens)
        assertNull(parsed[1].contextWindowTokens)
        assertNull(parsed[1].maxOutputTokens)
        assertNull(parsed[2].contextWindowTokens)
        assertNull(parsed[2].maxOutputTokens)
        assertEquals(128000, parsed[3].contextWindowTokens)
        assertEquals(4096, parsed[3].maxOutputTokens)
        assertEquals(listOf("model-a", "model-b", "model-c", "model-d"), ApiModelCatalog.parse(body))
    }

    @Test
    fun modelWithoutOptionalMetadata_keepsNullWindow() {
        val parsed = ApiModelCatalog.parseModels("""{"data":[{"id":"plain-model"}]}""")
        assertEquals(1, parsed.size)
        assertNull(parsed.single().contextWindowTokens)
        assertNull(parsed.single().maxOutputTokens)
    }

    @Test(expected = JSONException::class)
    fun errorResponse_isNotAValidCatalog() {
        ApiModelCatalog.parse("""{"error":{"message":"denied"}}""")
    }

    @Test(expected = JSONException::class)
    fun nonJsonResponse_isRejected() {
        ApiModelCatalog.parse("<html>Service unavailable</html>")
    }
}
