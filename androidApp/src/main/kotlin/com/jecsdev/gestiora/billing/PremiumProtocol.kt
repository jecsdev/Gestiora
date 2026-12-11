package com.jecsdev.gestiora.billing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.*
import java.security.interfaces.ECPublicKey
import java.security.spec.*
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import org.bouncycastle.asn1.*

internal const val PLAY_PACKAGE = "com.jecsdev.gestiora"
internal val ID = Regex("[A-Za-z0-9_-]{43}")
internal val OPERATION_ID = Regex("[A-Za-z0-9_-]{32}")
private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
internal fun b64(bytes: ByteArray): String = base64.encode(bytes)
internal fun unb64(value: String): ByteArray = base64.decode(value).also { require(b64(it) == value) }
internal fun hash(bytes: ByteArray): String = b64(MessageDigest.getInstance("SHA-256").digest(bytes))
internal fun operationId(): String = b64(ByteArray(24).also(SecureRandom()::nextBytes))

@Serializable
internal data class PublicJwk(val kty: String, val crv: String, val x: String, val y: String) {
    fun thumbprint(): String {
        require(kty == "EC" && crv == "P-256" && ID.matches(x) && ID.matches(y))
        return hash("""{"crv":"P-256","kty":"EC","x":"$x","y":"$y"}""".encodeToByteArray())
    }

    fun toKey(): PublicKey {
        thumbprint()
        val point = ECPoint(BigInteger(1, unb64(x)), BigInteger(1, unb64(y)))
        val parameters = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters.getParameterSpec(ECParameterSpec::class.java)))
    }

    companion object {
        fun from(key: ECPublicKey): PublicJwk =
            PublicJwk("EC", "P-256", b64(scalar(key.w.affineX)), b64(scalar(key.w.affineY)))
    }
}

private fun scalar(value: BigInteger): ByteArray {
    require(value.signum() >= 0 && value.bitLength() <= 256)
    val bytes = value.toByteArray()
    val size = minOf(bytes.size, 32)
    return ByteArray(32).also { bytes.copyInto(it, 32 - size, bytes.size - size) }
}

internal fun derToP1363(bytes: ByteArray): ByteArray {
    val sequence = ASN1Primitive.fromByteArray(bytes) as ASN1Sequence
    require(sequence.size() == 2)
    return scalar(ASN1Integer.getInstance(sequence.getObjectAt(0)).value) +
        scalar(ASN1Integer.getInstance(sequence.getObjectAt(1)).value)
}

internal fun p1363ToDer(bytes: ByteArray): ByteArray {
    require(bytes.size == 64)
    return DERSequence(arrayOf(
        ASN1Integer(BigInteger(1, bytes.copyOfRange(0, 32))),
        ASN1Integer(BigInteger(1, bytes.copyOfRange(32, 64))),
    )).encoded
}

internal class RequestProof(path: String, id: String, nonce: String, body: ByteArray) {
    private val lines = listOf("POST", path, id, nonce, hash(body)).joinToString("\n")
    val signedBytes = ("GESTIORA-PROOF-V1\n" + lines).encodeToByteArray()
    val integrityHash = hash(("GESTIORA-INTEGRITY-V1\n" + PLAY_PACKAGE + "\n" + lines).encodeToByteArray())
}

internal class InvalidInstallationKey : RuntimeException()

internal interface InstallationKey {
    val publicKey: PublicJwk
    fun sign(bytes: ByteArray): ByteArray
}

internal class AndroidInstallationKeys(environment: String) {
    private val alias = "gestiora.premium.installation.v1.$environment"

    @Synchronized
    fun get(create: Boolean): InstallationKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            if (!create) return null
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, store.provider.name).apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build())
                generateKeyPair()
            }
        }
        val entry = try {
            store.getEntry(alias, null) as KeyStore.PrivateKeyEntry
        } catch (_: UnrecoverableKeyException) {
            store.deleteEntry(alias)
            return if (create) get(true) else null
        }
        return object : InstallationKey {
            override val publicKey = PublicJwk.from(entry.certificate.publicKey as ECPublicKey)
            override fun sign(bytes: ByteArray): ByteArray = try {
                derToP1363(Signature.getInstance("SHA256withECDSA").apply {
                    initSign(entry.privateKey)
                    update(bytes)
                }.sign())
            } catch (_: KeyPermanentlyInvalidatedException) {
                throw InvalidInstallationKey()
            }
        }
    }

    @Synchronized
    fun replaceInvalidKey() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}
