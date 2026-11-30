package com.jecsdev.gestiora.billing

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.jecsdev.gestiora.domain.repository.EntitlementSource
import com.jecsdev.gestiora.domain.repository.PREMIUM_PRODUCT_ID
import com.jecsdev.gestiora.domain.repository.PremiumScope
import java.security.KeyStore
import java.security.Signature
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable

@Serializable private data class JwsHeader(val alg: String, val typ: String, val kid: String)
@Serializable private data class Confirmation(val jkt: String)
@Serializable private data class Claims(
    val v: Int, val iss: String, val aud: String, val sub: String, val env: String, val product: String,
    val source: String, val jti: String, val iat: Long, val exp: Long, val cnf: Confirmation,
    val test: Boolean, val scopes: List<String>,
)

internal data class SignedAccess(
    val source: EntitlementSource, val issuedAt: Long, val expiry: Long, val scopes: Set<PremiumScope>,
)

internal class EntitlementVerifier(private val config: PremiumConfig) {
    fun verify(token: String, installation: String, envelopeExpiry: Long): SignedAccess {
        require(token.length <= 8192 && ID.matches(installation))
        val parts = token.split('.')
        require(parts.size == 3 && parts.none { it.isEmpty() })
        val header = kotlinx.serialization.json.Json.decodeFromString<JwsHeader>(unb64(parts[0]).decodeToString())
        require(header.alg == "ES256" && header.typ == "JWT")
        val key = requireNotNull(config.publicKeys[header.kid])
        val valid = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(key)
            update((parts[0] + "." + parts[1]).encodeToByteArray())
        }.verify(p1363ToDer(unb64(parts[2])))
        require(valid)
        val claims = premiumJson.decodeFromString<Claims>(unb64(parts[1]).decodeToString())
        require(claims.v == 1 && claims.iss == config.issuer && claims.aud == config.audience &&
            claims.sub == installation && claims.cnf.jkt == installation && claims.env == config.environment &&
            claims.product == PREMIUM_PRODUCT_ID && OPERATION_ID.matches(claims.jti))
        val source = when (claims.source) {
            "VerifiedPurchase" -> EntitlementSource.VerifiedPurchase
            "AuthorizedReview" -> EntitlementSource.AuthorizedReview
            else -> error("Invalid entitlement source")
        }
        val commercial = source == EntitlementSource.VerifiedPurchase
        require(claims.test == (commercial && config.environment == "sandbox"))
        val maxSeconds = if (commercial) 72 * 3600 else 24 * 3600
        require(claims.iat > 0 && claims.exp == envelopeExpiry && claims.exp > claims.iat &&
            claims.exp - claims.iat <= maxSeconds && claims.exp <= Long.MAX_VALUE / 1000)
        val scopeByClaim = PremiumScope.entries.associateBy { it.claim }
        require(claims.scopes.isNotEmpty() && claims.scopes.toSet().size == claims.scopes.size)
        return SignedAccess(source, claims.iat, claims.exp, claims.scopes.map { scopeByClaim.getValue(it) }.toSet())
    }
}

@Serializable
internal data class PremiumTime(val boot: Int, val wallMillis: Long, val elapsedMillis: Long) {
    fun remaining(grant: SignedAccess, serverSeconds: Long, now: PremiumTime): Long? {
        if (boot < 0 || boot != now.boot || now.elapsedMillis < elapsedMillis) return null
        val elapsed = now.elapsedMillis - elapsedMillis
        if (elapsed > 72 * 3_600_000L || wallMillis <= 0 || now.wallMillis <= 0) return null
        val wallDelta = now.wallMillis - wallMillis
        if (wallDelta !in (elapsed - 120_000)..(elapsed + 120_000)) return null
        return ((grant.expiry - serverSeconds) * 1000 - elapsed).takeIf { it > 0 }
    }
}

internal fun androidPremiumClock(context: Context): () -> PremiumTime {
    val boot = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)
    return { PremiumTime(boot, System.currentTimeMillis(), SystemClock.elapsedRealtime()) }
}

@Serializable internal data class CachedGrant(
    val token: String, val expiry: Long, val installation: String, val serverSeconds: Long, val time: PremiumTime,
)

@Serializable internal data class PendingMutation(
    val action: String, val installation: String, val body: String, val time: PremiumTime,
)

internal interface PremiumVault {
    fun read(name: String): String?
    fun write(name: String, value: String?)
}

/** Private preferences hold ciphertext only. The key and entries are separate from clinical storage. */
internal class AndroidPremiumVault(context: Context, environment: String) : PremiumVault {
    private val prefs = context.getSharedPreferences("gestiora_premium_v1_$environment", Context.MODE_PRIVATE)
    private val alias = "gestiora.premium.vault.v1.$environment"

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, store.provider.name).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized
    override fun read(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        val storedKey = key(create = false) ?: return null
        val bytes = unb64(stored)
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, storedKey, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            updateAAD(name.encodeToByteArray())
        }
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    @Synchronized
    override fun write(name: String, value: String?) {
        val edit = prefs.edit()
        if (value == null) edit.remove(name) else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, requireNotNull(key(create = true)))
                updateAAD(name.encodeToByteArray())
            }
            check(cipher.iv.size == 12)
            edit.putString(name, b64(cipher.iv + cipher.doFinal(value.encodeToByteArray())))
        }
        check(edit.commit())
    }
}
