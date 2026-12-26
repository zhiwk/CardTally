package com.example.cardtally.util

import com.example.cardtally.network.MiniMaxConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AiDirectoryShareConsentDialogTest {
    private fun config(url: String) = MiniMaxConfig(
        apiKey = "secret-api-key",
        model = "deepseek-flash",
        requestUrl = url
    )

    @Test
    fun destinationAndFullAddressShowRealEndpointWithoutSecrets() {
        val custom = config("https://user:secret@api.deepseek.com:8443/v1/chat/completions?api_key=secret")
        assertEquals("https://api.deepseek.com:8443", AiDirectoryShareConsentDialog.destinationLabel(custom))
        val full = requireNotNull(AiDirectoryShareConsentDialog.fullAddress(custom))
        assertEquals("https://api.deepseek.com:8443/v1/chat/completions", full)
        assertFalse(full.contains("secret"))
        assertFalse(full.contains("api_key"))
        assertFalse(full.contains("user:"))
    }

    @Test
    fun standardHttpsPortIsOmittedAndPathIsPreserved() {
        val config = config("https://api.deepseek.com:443/v1/chat/completions")
        assertEquals("https://api.deepseek.com", AiDirectoryShareConsentDialog.destinationLabel(config))
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiDirectoryShareConsentDialog.fullAddress(config)
        )
    }

    @Test
    fun invalidAddressFallsBackInsteadOfShowingRawInput() {
        val invalid = config("not a url secret-token")
        assertNull(AiDirectoryShareConsentDialog.destinationLabel(invalid))
        assertNull(AiDirectoryShareConsentDialog.fullAddress(invalid))
    }

    @Test
    fun cardNumberLikeAccountNameIsMaskedForDisplay() {
        assertEquals(
            "Bank [card number hidden]",
            AiDirectoryShareConsentDialog.maskCardNumbers(
                "Bank 4111 2222 3333 4444", "[card number hidden]"
            )
        )
        assertEquals(
            "尾号 1234",
            AiDirectoryShareConsentDialog.maskCardNumbers("尾号 1234", "[卡号已隐藏]")
        )
    }
}
