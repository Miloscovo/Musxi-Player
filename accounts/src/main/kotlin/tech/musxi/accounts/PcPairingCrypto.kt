package tech.musxi.accounts

import org.json.JSONArray
import org.json.JSONObject
import org.whispersystems.curve25519.Curve25519
import org.whispersystems.curve25519.Curve25519KeyPair
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for LAN pairing (X25519 + HKDF-SHA256 + AES-256-GCM).
 * Matches `services/lan-pairing-crypto.cjs` byte-for-byte. Zero credential logging.
 */
internal object PcPairingCrypto {
    private val INFO_PREFIX = "Musxi.LanPair.v1.Key".toByteArray(StandardCharsets.UTF_8)
    private val RANDOM = SecureRandom()

    data class KeyPairRaw(val publicRaw: ByteArray, val privateRaw: ByteArray) {
        val publicB64Url: String get() = encodeB64Url(publicRaw)
    }

    fun generateKeyPair(): KeyPairRaw {
        val kp: Curve25519KeyPair = Curve25519.getInstance(Curve25519.JAVA).generateKeyPair()
        return KeyPairRaw(kp.publicKey, kp.privateKey)
    }

    fun seal(
        payloadJson: JSONObject,
        sessionId: String,
        code: String,
        pcPubB64Url: String,
        keyPair: KeyPairRaw = generateKeyPair(),
    ): JSONObject {
        val pcPubRaw = decodeB64Url(pcPubB64Url, 32)
        val curve = Curve25519.getInstance(Curve25519.JAVA)
        val shared = curve.calculateAgreement(pcPubRaw, keyPair.privateRaw)
        var aesKey: ByteArray? = null
        var plainBytes: ByteArray? = null
        try {
            if (shared.size != 32 || MessageDigest.isEqual(shared, ByteArray(32))) {
                throw GeneralSecurityException("Invalid shared secret")
            }
            aesKey = deriveAesKey(shared, sessionId, code, pcPubRaw, keyPair.publicRaw)
            val iv = ByteArray(12).also { RANDOM.nextBytes(it) }
            val phonePubB64Url = keyPair.publicB64Url
            val aad = buildAad(sessionId, code, pcPubB64Url, phonePubB64Url)
            plainBytes = payloadJson.toString().toByteArray(StandardCharsets.UTF_8)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            val sealed = cipher.doFinal(plainBytes)

            return JSONObject()
                .put("v", 1)
                .put("sessionId", sessionId)
                .put("phonePubKey", phonePubB64Url)
                .put("iv", encodeB64Url(iv))
                .put("ciphertext", encodeB64Url(sealed))
        } finally {
            shared.fill(0)
            aesKey?.fill(0)
            plainBytes?.fill(0)
        }
    }

    internal fun openForVerification(
        envelope: JSONObject,
        sessionId: String,
        code: String,
        pcPublicRaw: ByteArray,
        pcPrivateRaw: ByteArray,
    ): JSONObject {
        val phonePubB64Url = envelope.getString("phonePubKey")
        val phonePubRaw = decodeB64Url(phonePubB64Url, 32)
        val iv = decodeB64Url(envelope.getString("iv"), 12)
        val sealed = decodeB64Url(envelope.getString("ciphertext"))
        val shared = Curve25519.getInstance(Curve25519.JAVA).calculateAgreement(phonePubRaw, pcPrivateRaw)
        var aesKey: ByteArray? = null
        var plainBytes: ByteArray? = null
        try {
            if (shared.size != 32 || MessageDigest.isEqual(shared, ByteArray(32))) {
                throw GeneralSecurityException("Invalid shared secret")
            }
            aesKey = deriveAesKey(shared, sessionId, code, pcPublicRaw, phonePubRaw)
            val aad = buildAad(sessionId, code, encodeB64Url(pcPublicRaw), phonePubB64Url)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            plainBytes = cipher.doFinal(sealed)
            return JSONObject(String(plainBytes, StandardCharsets.UTF_8))
        } finally {
            shared.fill(0)
            aesKey?.fill(0)
            plainBytes?.fill(0)
        }
    }

    internal fun deriveAesKey(
        sharedSecret: ByteArray,
        sessionId: String,
        code: String,
        pcPubRaw: ByteArray,
        phonePubRaw: ByteArray,
    ): ByteArray {
        val salt = "Musxi.LanPair.v1|$sessionId|$code".toByteArray(StandardCharsets.UTF_8)
        val info = ByteArray(INFO_PREFIX.size + pcPubRaw.size + phonePubRaw.size + 1)
        var offset = 0
        System.arraycopy(INFO_PREFIX, 0, info, offset, INFO_PREFIX.size); offset += INFO_PREFIX.size
        System.arraycopy(pcPubRaw, 0, info, offset, pcPubRaw.size); offset += pcPubRaw.size
        System.arraycopy(phonePubRaw, 0, info, offset, phonePubRaw.size); offset += phonePubRaw.size
        info[offset] = 0x01

        val prk = hmacSha256(salt, sharedSecret)
        val expandInput = ByteArray(info.size + 1)
        System.arraycopy(info, 0, expandInput, 0, info.size)
        expandInput[info.size] = 0x01
        return try {
            hmacSha256(prk, expandInput)
        } finally {
            prk.fill(0)
            expandInput.fill(0)
        }
    }

    private fun buildAad(
        sessionId: String,
        code: String,
        pcPubB64Url: String,
        phonePubB64Url: String,
    ): ByteArray = "musxi-pair-v1|$sessionId|$code|$pcPubB64Url|$phonePubB64Url".toByteArray(StandardCharsets.UTF_8)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    internal fun encodeB64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    internal fun decodeB64Url(value: String, expectedLength: Int? = null): ByteArray {
        val decoded = Base64.getUrlDecoder().decode(value)
        if (expectedLength != null && decoded.size != expectedLength) {
            throw IllegalArgumentException("Invalid key length")
        }
        return decoded
    }

    internal fun buildPayloadJson(
        sessionId: String,
        code: String,
        sentAtMs: Long,
        accounts: JSONArray,
    ): JSONObject = JSONObject()
        .put("v", 1)
        .put("sessionId", sessionId)
        .put("code", code)
        .put("sentAtMs", sentAtMs)
        .put("accounts", accounts)
}
