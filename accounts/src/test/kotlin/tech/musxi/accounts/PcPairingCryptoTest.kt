package tech.musxi.accounts

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class PcPairingCryptoTest {
    @Test
    fun `decrypts cross-platform vector sealed by Node crypto`() {
        val sessionId = "00112233445566778899aabbccddeeff"
        val code = "7391"
        val pcPubRaw = PcPairingCrypto.decodeB64Url("EbxajdHijIBWeI5svPSHqxExtdJCwB3ofTH1buYsxFE", 32)
        val pcPrivRaw = PcPairingCrypto.decodeB64Url("YAG9soC_KWf8ZVbCHhnLGQiLVuiNgUrKNUNgcKkFlWQ", 32)
        val envelope = JSONObject(
            """
            {
              "v": 1,
              "sessionId": "00112233445566778899aabbccddeeff",
              "phonePubKey": "sofiGdjJehdnbOcYhSRM3g1u64_nfZF2o7ILgy6vUl4",
              "iv": "KiIMCB1X3ava89fv",
              "ciphertext": "ktv5EXfubmim7YoJJtvBVAd3lTMfEWUi1SQikrVzlxACPREdJm0EA-SpLnfnCaHz79BGmFihY4_M5CTDxJ5n2ImY05n8mEetTTzbb3MgXKrYzQ-Hjo6a2IboI9xUt7hYVBksinz9JQ7KnqasBTtGDO2L5Q8Os9y79pgAD-luDaYY-9G3t2sPH7QyAV8CdKu4QI9RpRweo6_Ej93uExTB3hN9ZCTWjD9LcY-WXbp_HobmaA"
            }
            """.trimIndent()
        )

        val opened = PcPairingCrypto.openForVerification(envelope, sessionId, code, pcPubRaw, pcPrivRaw)
        assertEquals(1, opened.getInt("v"))
        assertEquals(sessionId, opened.getString("sessionId"))
        assertEquals(code, opened.getString("code"))
        val first = opened.getJSONArray("accounts").getJSONObject(0)
        assertEquals("netease", first.getString("platform"))
        assertEquals("vector_u", first.getJSONObject("cookies").getString("MUSIC_U"))
    }

    @Test
    fun `seals and opens round-trip and rejects wrong code or tampered ciphertext`() {
        val pcPair = PcPairingCrypto.generateKeyPair()
        val sessionId = "fedcba9876543210fedcba9876543210"
        val code = "4829"
        val payload = PcPairingCrypto.buildPayloadJson(
            sessionId = sessionId,
            code = code,
            sentAtMs = 1733550000000L,
            accounts = JSONArray().put(
                JSONObject().put("platform", "kugou").put("token", "tok123").put("userId", "999")
            ),
        )

        val envelope = PcPairingCrypto.seal(payload, sessionId, code, pcPair.publicB64Url)
        val opened = PcPairingCrypto.openForVerification(
            envelope,
            sessionId,
            code,
            pcPair.publicRaw,
            pcPair.privateRaw,
        )
        assertEquals("tok123", opened.getJSONArray("accounts").getJSONObject(0).getString("token"))

        assertThrows(GeneralSecurityException::class.java) {
            PcPairingCrypto.openForVerification(envelope, sessionId, "0000", pcPair.publicRaw, pcPair.privateRaw)
        }

        val tampered = JSONObject(envelope.toString())
        val ct = tampered.getString("ciphertext")
        val flipped = (if (ct.first() == 'A') 'B' else 'A') + ct.drop(1)
        tampered.put("ciphertext", flipped)
        assertThrows(GeneralSecurityException::class.java) {
            PcPairingCrypto.openForVerification(tampered, sessionId, code, pcPair.publicRaw, pcPair.privateRaw)
        }
    }
}
