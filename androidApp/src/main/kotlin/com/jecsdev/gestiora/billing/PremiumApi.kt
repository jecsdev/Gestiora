package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.BuildConfig
import com.jecsdev.gestiora.domain.repository.PREMIUM_PRODUCT_ID
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ByteArrayContent
import io.ktor.utils.io.readRemaining
import java.net.URI
import java.security.PublicKey
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal const val REGISTER = "/v1/installations/register"
internal const val VERIFY = "/v1/billing/google/verify"
internal const val DEVICES = "/v1/premium/devices"
internal const val REFRESH = "/v1/premium/refresh"
internal const val REVIEW = "/v1/review/activate"

internal val premiumJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

internal enum class PremiumIssue {
    Unavailable, Configuration, Integrity, Unauthorized, InvalidCode, Conflict, Expired, Rejected,
}

internal class PremiumFailure(
    val issue: PremiumIssue, val retryable: Boolean = issue == PremiumIssue.Unavailable,
    val billingDisabledBeforeExecution: Boolean = false,
) : RuntimeException()

internal class PremiumConfig(
    val origin: String,
    val issuer: String,
    val audience: String,
    val environment: String,
    val publicKeys: Map<String, PublicKey>,
    val project: Long,
    val remote: Boolean,
    val checkout: Boolean,
    management: Boolean = checkout,
) {
    val available: Boolean = remote && validHttps(origin, originOnly = true) && validHttps(issuer) &&
        audience == PLAY_PACKAGE && environment in setOf("production", "sandbox") && publicKeys.isNotEmpty()
    val commercial: Boolean = available && project > 0
    val checkoutReady: Boolean = commercial && checkout
    val managementReady: Boolean = commercial && management

    companion object {
        fun fromBuild(): PremiumConfig {
            val keys = runCatching {
                premiumJson.decodeFromString<Map<String, PublicJwk>>(BuildConfig.PREMIUM_PUBLIC_KEYS)
                    .mapValues { it.value.toKey() }
            }.getOrDefault(emptyMap())
            return PremiumConfig(BuildConfig.PREMIUM_ORIGIN, BuildConfig.PREMIUM_ISSUER,
                BuildConfig.PREMIUM_AUDIENCE, BuildConfig.PREMIUM_ENVIRONMENT, keys,
                BuildConfig.PREMIUM_PROJECT_NUMBER, BuildConfig.PREMIUM_REMOTE, BuildConfig.PREMIUM_CHECKOUT,
                BuildConfig.PREMIUM_MANAGEMENT)
        }

        private fun validHttps(value: String, originOnly: Boolean = false): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null &&
                (!originOnly || (uri.rawPath in listOf("", "/") && uri.rawQuery == null))
        }.getOrDefault(false)
    }
}

internal fun premiumHttp(timeoutMillis: Long = 10_000): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = timeoutMillis
        connectTimeoutMillis = minOf(4_000, timeoutMillis)
        socketTimeoutMillis = timeoutMillis
    }
    engine { config { retryOnConnectionFailure(false); followRedirects(false); followSslRedirects(false) } }
}

@Serializable internal data class VersionRequest(val v: Int = 1)
@Serializable internal data class ChallengeRequest(val installationId: String, val action: String = "challenge", val v: Int = 1)
@Serializable internal data class ChallengeDto(val nonce: String, val expiresAt: Long, val v: Int)
@Serializable internal data class RegisterRequest(val action: String, val publicKey: PublicJwk, val v: Int = 1)
@Serializable internal data class InstallationDto(val installationId: String, val v: Int)
@Serializable internal data class VerifyRequest(val purchaseToken: String, val autoRestore: Boolean, val productId: String = PREMIUM_PRODUCT_ID, val v: Int = 1)
@Serializable internal data class ReviewRequest(val code: String, val v: Int = 1)
@Serializable internal data class DeviceRequest(
    val action: String, val operationId: String? = null, val targetInstallation: String? = null,
    val replaceInstallation: String? = null, val purchaseToken: String? = null,
    val authorization: RecoveryAuthorization? = null, val v: Int = 1,
)
@Serializable internal data class RecoveryAuthorization(val type: String, val challenge: String? = null, val code: String? = null)
@Serializable internal data class DeviceDto(val installationId: String, val authorizedAt: Long, val manager: Boolean = true)
@Serializable internal data class DevicesDto(
    val v: Int, val playAccountBinding: String? = null, val devices: List<DeviceDto>? = null,
    val challenge: String? = null, val expiresAt: Long? = null, val recoveryCode: String? = null, val status: String? = null,
)
@Serializable internal data class DecisionDto(
    val v: Int, val result: String, val entitlement: String? = null, val expiresAt: Long? = null,
    val code: String? = null, val recoveryCode: String? = null,
)
@Serializable private data class ErrorDto(val v: Int, val error: String? = null, val code: String? = null)

internal inline fun <reified T> requestBytes(body: T): ByteArray =
    premiumJson.encodeToString(body).encodeToByteArray()

internal data class PremiumReply(val payload: JsonObject, val serverSeconds: Long?, val roundTripMillis: Long) {
    inline fun <reified T> decode(): T = premiumJson.decodeFromJsonElement(payload)
}

internal class PremiumApi(
    private val client: HttpClient,
    origin: String,
    private val integrity: suspend (String) -> String,
) {
    private val origin = origin.trimEnd('/')

    suspend fun register(key: InstallationKey, commercial: Boolean): String {
        val action = if (commercial) "register" else "register_review"
        val response = signed(REGISTER, requestBytes(RegisterRequest(action, key.publicKey)), key, commercial, retry = true)
            .decode<InstallationDto>()
        require(response.v == 1 && response.installationId == key.publicKey.thumbprint())
        return response.installationId
    }

    suspend fun signed(
        path: String, bytes: ByteArray, key: InstallationKey, sensitive: Boolean, retry: Boolean = false,
    ): PremiumReply {
        try {
            return signedOnce(path, bytes, key, sensitive)
        } catch (failure: PremiumFailure) {
            if (!retry || !failure.retryable) throw failure
        }
        delay(350)
        try {
            return signedOnce(path, bytes, key, sensitive)
        } catch (failure: PremiumFailure) {
            // A later refusal cannot prove that the first request was never applied.
            if (failure.billingDisabledBeforeExecution) throw PremiumFailure(failure.issue)
            throw failure
        }
    }

    private suspend fun signedOnce(path: String, bytes: ByteArray, key: InstallationKey, sensitive: Boolean): PremiumReply {
        val id = key.publicKey.thumbprint()
        val challenge = post(REGISTER, requestBytes(ChallengeRequest(id)),
            diagnosticStage = "challenge".takeIf { sensitive }).decode<ChallengeDto>()
        require(challenge.v == 1 && OPERATION_ID.matches(challenge.nonce) && challenge.expiresAt > 0)
        val proof = RequestProof(path, id, challenge.nonce, bytes)
        val headers = mapOf(
            "X-Gestiora-Installation" to id,
            "X-Gestiora-Nonce" to challenge.nonce,
            "X-Gestiora-Signature" to b64(key.sign(proof.signedBytes)),
        )
        return post(path, bytes, if (sensitive) headers + ("X-Gestiora-Integrity" to integrity(proof.integrityHash)) else headers,
            diagnosticStage = "signed_post".takeIf { sensitive })
    }

    private suspend fun post(
        path: String, bytes: ByteArray, headers: Map<String, String> = emptyMap(), diagnosticStage: String? = null,
    ): PremiumReply {
        diagnosticStage?.let { premiumIntegrityDiagnostic("${it}_start") }
        require(bytes.size <= 16 * 1024)
        try {
            val started = System.nanoTime()
            return client.preparePost(origin + path) {
                headers.forEach { (name, value) -> header(name, value) }
                setBody(ByteArrayContent(bytes, ContentType.Application.Json))
            }.execute { response ->
                val status = response.status.value
                diagnosticStage?.let { premiumIntegrityDiagnostic("${it}_http", status) }
                val raw = response.bodyAsChannel().readRemaining(65_537).readByteArray()
                require(raw.size <= 65_536)
                if (status != 200) {
                    val code = runCatching { premiumJson.decodeFromString<ErrorDto>(raw.decodeToString()) }
                        .getOrNull()?.takeIf { it.v == 1 }?.let { it.error ?: it.code }
                    val issue = issueFor(status, code)
                    throw PremiumFailure(issue, retryable = status in 500..599 && issue == PremiumIssue.Unavailable,
                        billingDisabledBeforeExecution = path == DEVICES && status == 503 && code == "billing_disabled")
                }
                val date = response.headers[HttpHeaders.Date]?.let(::httpDate)
                val elapsed = (System.nanoTime() - started) / 1_000_000
                PremiumReply(premiumJson.decodeFromString<JsonObject>(raw.decodeToString()), date, elapsed)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PremiumFailure) {
            throw failure
        } catch (_: java.io.IOException) {
            diagnosticStage?.let { premiumIntegrityDiagnostic("${it}_io_error") }
            throw PremiumFailure(PremiumIssue.Unavailable)
        } catch (_: Exception) {
            throw PremiumFailure(PremiumIssue.Configuration)
        }
    }

    private fun httpDate(value: String): Long? = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
            isLenient = false
        }.parse(value)?.time?.div(1000)
    }.getOrNull()
}

internal fun issueFor(status: Int, code: String?): PremiumIssue = when {
    code in setOf("billing_disabled", "sales_paused", "configuration_unavailable", "commercial_disabled") -> PremiumIssue.Configuration
    status in 500..599 || status == 429 -> PremiumIssue.Unavailable
    status == 409 -> PremiumIssue.Conflict
    code == "recovery_denied" -> PremiumIssue.InvalidCode
    code == "device_unauthorized" -> PremiumIssue.Unauthorized
    status == 403 && code?.startsWith("integrity") == true -> PremiumIssue.Integrity
    status == 401 -> PremiumIssue.Configuration
    status == 403 -> PremiumIssue.Rejected
    else -> PremiumIssue.Configuration
}
