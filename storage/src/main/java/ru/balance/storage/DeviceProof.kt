package ru.balance.storage

import android.content.Context
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlinx.serialization.json.*

/** Прежний токен связывает установку 1.3.1 с новым неэкспортируемым ключом. */
internal class DeviceProof(private val context: Context) {
    fun request(nonce: String, role: String, token: String, lease: String?, claim: Boolean): JsonObject {
        require(nonce.matches(Regex("[a-f0-9]{64}")))
        val alias = "balance-phone-v2"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
        }
        val mode = if (claim) "claim" else "resume"
        val id = requireNotNull(Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID))
        val install = MessageDigest.getInstance("SHA-256").digest("balance-v2:$id".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(store.getKey(alias, null) as PrivateKey)
            update("balance-v2|$nonce|$mode|$role|$install|$token".toByteArray())
            sign()
        }
        return buildJsonObject {
            put("mode",mode)
            put("role",role)
            put("nonce",nonce)
            put("install",install)
            put("token",token)
            put("lease",lease.orEmpty())
            put("pub",Base64.encodeToString(store.getCertificate(alias).publicKey.encoded,Base64.NO_WRAP))
            put("signature",Base64.encodeToString(signature,Base64.NO_WRAP))
            put("model",android.os.Build.MODEL.take(80))
        }
    }
}
