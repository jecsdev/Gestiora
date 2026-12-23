package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.domain.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class RemotePremium(
    val config: PremiumConfig,
    private val api: PremiumApi,
    private val vault: PremiumVault,
    private val keys: (Boolean) -> InstallationKey?,
    private val time: () -> PremiumTime,
    private val clearInvalidKey: () -> Unit,
) : PurchaseVerification {
    private val lock = Mutex()
    private val verifier = EntitlementVerifier(config)
    private val access = MutableStateFlow<PremiumEntitlement?>(null)
    val entitlement = access.asStateFlow()
    override val available get() = config.commercial
    @Volatile private var current: Lease? = null
    private var loaded = false
    private var registered = ""
    private var registeredCommercial = false
    private var refreshAfter = 0L
    private var failures = 0

    fun hasAccess(scope: PremiumScope? = null): Boolean {
        val lease = current ?: return false
        return (scope == null || scope in lease.grant.scopes) &&
            lease.cache.time.remaining(lease.grant, lease.cache.serverSeconds, time()) != null
    }

    suspend fun initialize() = locked { load() }

    suspend fun reconcile(force: Boolean = false, reconnected: Boolean = false) = locked {
        load()
        if (!config.available) return@locked
        val now = time().elapsedMillis
        val lease = current ?: return@locked
        if (!hasAccess()) access.value = null
        if (now < refreshAfter || (!force && !reconnected && hasAccess() && now < lease.refreshAt)) return@locked
        refreshAfter = now + 60_000
        try {
            val key = keys(false)
            if (key == null || key.publicKey.thumbprint() != lease.cache.installation) {
                clear()
                return@locked
            }
            val reply = api.signed(REFRESH, requestBytes(VersionRequest()), key, sensitive = false, retry = force)
            val result = reply.decode<DecisionDto>()
            require(result.v == 1)
            when (result.result) {
                "Verified" -> {
                    accept(reply, key, null)
                    refreshAfter = now + 60_000
                }
                "Rejected" -> if (result.code == "no_entitlement" || result.code == "purchase_binding") clear()
                    else defer()
                else -> defer()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PremiumFailure) {
            if (failure.issue == PremiumIssue.Unauthorized) clear() else defer()
        } catch (failure: InvalidInstallationKey) {
            throw failure
        } catch (_: Exception) {
            defer()
        }
    }

    suspend fun prepare(): String = locked {
        if (!config.checkoutReady) throw PremiumFailure(PremiumIssue.Configuration)
        val key = registration(commercial = true)
        val value = device("prepare", key, retry = true).decode<DevicesDto>()
        require(value.v == 1)
        requireNotNull(value.playAccountBinding).also { require(OPERATION_ID.matches(it) || ID.matches(it)) }
    }

    override suspend fun verify(proof: PurchaseProof): PurchaseVerificationResult = locked {
        if (!available || proof.productId != PREMIUM_PRODUCT_ID) return@locked PurchaseVerificationResult.Unavailable
        try {
            val key = registration(commercial = true)
            val reply = api.signed(VERIFY, requestBytes(VerifyRequest(proof.token, autoRestore = true)), key, sensitive = true)
            val decision = reply.decode<DecisionDto>()
            require(decision.v == 1)
            when (decision.result) {
                "Verified" -> PurchaseVerificationResult.Verified(accept(reply, key, EntitlementSource.VerifiedPurchase))
                "Rejected" -> when (decision.code) {
                    "purchase_binding" -> PurchaseVerificationResult.RestoreRequired
                    "subscription_inactive", "purchase_not_found", "purchase_replaced" -> PurchaseVerificationResult.Expired
                    else -> PurchaseVerificationResult.Rejected
                }
                else -> PurchaseVerificationResult.Unavailable
            }
        } catch (failure: PremiumFailure) {
            when (failure.issue) {
                PremiumIssue.Integrity -> PurchaseVerificationResult.IntegrityError
                PremiumIssue.Unauthorized -> PurchaseVerificationResult.RestoreRequired
                else -> PurchaseVerificationResult.Unavailable
            }
        }
    }

    suspend fun activateReview(code: String) = locked {
        requireRemote()
        if (!Regex("[A-Za-z0-9_-]{24,128}").matches(code)) throw PremiumFailure(PremiumIssue.InvalidCode)
        val key = registration(commercial = false)
        val reply = api.signed(REVIEW, requestBytes(ReviewRequest(code)), key, sensitive = false)
        accept(reply, key, EntitlementSource.AuthorizedReview)
    }

    suspend fun recoveryInstallation(): String = locked {
        if (!available) throw PremiumFailure(PremiumIssue.Configuration)
        registration(commercial = true).publicKey.thumbprint()
    }

    suspend fun devices(): List<DeviceDto> = locked {
        requireCommercial()
        val key = registration(commercial = false)
        device("list", key, retry = true).decode<DevicesDto>().let {
            require(it.v == 1)
            requireNotNull(it.devices).onEach { item ->
                require(ID.matches(item.installationId) && item.authorizedAt > 0)
            }
        }
    }

    suspend fun revokeDevice(target: String) = locked {
        requireCommercial()
        require(ID.matches(target))
        val key = registration(commercial = true)
        val result = api.signed(DEVICES, requestBytes(DeviceRequest("revoke_device", targetInstallation = target)), key, sensitive = true)
            .decode<DevicesDto>()
        require(result.v == 1 && result.status == "ok")
        if (target == key.publicKey.thumbprint()) clear()
    }

    suspend fun mutate(request: DeviceRequest): RecoveryOutput = locked {
        requireCommercial()
        val key = registration(commercial = true)
        val id = key.publicKey.thumbprint()
        val existing = pending(id)
        if (existing != null) throw PremiumFailure(PremiumIssue.Conflict)
        val body = requestBytes(request.copy(operationId = operationId()))
        vault.write(PENDING, premiumJson.encodeToString(PendingMutation(request.action, id, b64(body), time())))
        submitMutation(request.action, body, key)
    }

    suspend fun retryMutation(): RecoveryOutput = locked {
        requireCommercial()
        val key = registration(commercial = true)
        val pending = pending(key.publicKey.thumbprint()) ?: throw PremiumFailure(PremiumIssue.Conflict)
        submitMutation(pending.action, unb64(pending.body), key, replay = true)
    }

    suspend fun pendingStatus(): RecoveryOutput = locked {
        if (!config.commercial) return@locked RecoveryOutput()
        val id = keys(false)?.publicKey?.thumbprint() ?: return@locked RecoveryOutput()
        val code = vault.read(CODE)?.removePrefix("$id:")?.takeIf(ID::matches)
        RecoveryOutput(code = code, pending = pending(id) != null)
    }

    suspend fun dismissCode() = locked { vault.write(CODE, null) }

    private suspend fun submitMutation(action: String, body: ByteArray, key: InstallationKey, replay: Boolean = false): RecoveryOutput {
        try {
            val reply = api.signed(DEVICES, body, key, sensitive = true, retry = true)
            val value = if (action == "restore") {
                accept(reply, key, EntitlementSource.VerifiedPurchase)
                RecoveryOutput(code = reply.decode<DecisionDto>().recoveryCode)
            } else {
                val result = reply.decode<DevicesDto>()
                require(result.v == 1)
                when (action) {
                    "pair" -> {
                        val challenge = requireNotNull(result.challenge)
                        val expiry = requireNotNull(result.expiresAt)
                        require(ID.matches(challenge) && expiry > 0)
                        val transit = (reply.roundTripMillis + 999) / 1000
                        val seconds = ((reply.serverSeconds?.let { expiry - it } ?: 300) - transit).coerceIn(0, 300)
                        RecoveryOutput(challenge = challenge, challengeSeconds = seconds)
                    }
                    "rotate_code" -> {
                        require(result.status == "ok")
                        RecoveryOutput(code = requireNotNull(result.recoveryCode))
                    }
                    else -> {
                        require(result.status == "ok")
                        vault.write(CODE, null)
                        RecoveryOutput()
                    }
                }
            }
            value.code?.let { code ->
                require(ID.matches(code))
                vault.write(CODE, key.publicKey.thumbprint() + ":" + code)
            }
            vault.write(PENDING, null)
            return value
        } catch (failure: PremiumFailure) {
            if ((!replay && failure.billingDisabledBeforeExecution) || failure.issue in setOf(PremiumIssue.Conflict, PremiumIssue.InvalidCode,
                    PremiumIssue.Unauthorized, PremiumIssue.Rejected, PremiumIssue.Expired)
            ) vault.write(PENDING, null)
            throw failure
        }
    }

    private fun pending(id: String): PendingMutation? {
        val saved = decodeVault<PendingMutation>(PENDING) ?: return null
        // Receipts survive device reboot. The server also enforces the receipt and challenge windows.
        val now = time()
        val age = if (saved.time.boot >= 0 && saved.time.boot == now.boot) now.elapsedMillis - saved.time.elapsedMillis
            else (now.wallMillis - saved.time.wallMillis).coerceAtLeast(0)
        if (saved.installation == id && age in 0..(7 * 86_400_000L)) return saved
        vault.write(PENDING, null)
        return null
    }

    private suspend fun device(action: String, key: InstallationKey, retry: Boolean) =
        api.signed(DEVICES, requestBytes(DeviceRequest(action)), key, sensitive = action != "list", retry = retry)

    private suspend fun registration(commercial: Boolean): InstallationKey {
        val key = requireNotNull(keys(true))
        val id = key.publicKey.thumbprint()
        if (current?.cache?.installation?.let { it != id } == true) clear()
        if (registered != id || (commercial && !registeredCommercial)) {
            api.register(key, commercial)
            registered = id
            registeredCommercial = commercial
        }
        return key
    }

    private fun load() {
        if (loaded || !config.available) return
        val stored = decodeVault<CachedGrant>(GRANT)
        if (stored != null) {
            val id = keys(false)?.publicKey?.thumbprint()
            val signed = runCatching { verifier.verify(stored.token, requireNotNull(id), stored.expiry) }.getOrNull()
            if (signed == null || id != stored.installation || stored.serverSeconds !in signed.issuedAt until signed.expiry) {
                clear()
            } else {
                publish(stored, signed)
            }
        }
        loaded = true
    }

    private fun accept(reply: PremiumReply, key: InstallationKey, expected: EntitlementSource?): PremiumEntitlement {
        val result = reply.decode<DecisionDto>()
        require(result.v == 1)
        if (result.result == "Rejected" && result.code == "review_unavailable") throw PremiumFailure(PremiumIssue.InvalidCode)
        if (result.result != "Verified") throw PremiumFailure(PremiumIssue.Rejected)
        val token = requireNotNull(result.entitlement)
        val installation = key.publicKey.thumbprint()
        val signed = verifier.verify(token, installation, requireNotNull(result.expiresAt))
        require(expected == null || signed.source == expected)
        // A fresh signed iat is the lower bound. A corroborating HTTPS Date can only shorten the grant.
        val roundTripSeconds = (reply.roundTripMillis + 999) / 1000
        val server = maxOf(signed.issuedAt, reply.serverSeconds ?: signed.issuedAt) + roundTripSeconds
        require(server - signed.issuedAt <= 120 && server < signed.expiry)
        val cache = CachedGrant(token, signed.expiry, installation, server, time())
        requireNotNull(cache.time.remaining(signed, server, cache.time))
        vault.write(GRANT, premiumJson.encodeToString(cache))
        return requireNotNull(publish(cache, signed))
    }

    private fun publish(cache: CachedGrant, signed: SignedAccess): PremiumEntitlement? {
        val lifetime = (signed.expiry - cache.serverSeconds) * 1000
        current = Lease(cache, signed, cache.time.elapsedMillis + lifetime - minOf(lifetime / 4, 3_600_000))
        failures = 0
        refreshAfter = 0
        return cache.time.remaining(signed, cache.serverSeconds, time())?.let {
            PremiumEntitlement(signed.source, it, signed.scopes)
        }.also { access.value = it }
    }

    private fun defer() {
        val backoff = minOf(60_000L shl failures.coerceAtMost(5), 30 * 60_000L)
        failures++
        refreshAfter = time().elapsedMillis + backoff
    }

    private fun clear() {
        current = null
        access.value = null
        vault.write(GRANT, null)
    }

    private inline fun <reified T> decodeVault(name: String): T? =
        runCatching { vault.read(name)?.let { premiumJson.decodeFromString<T>(it) } }.getOrNull()

    private fun requireRemote() {
        if (!config.available) throw PremiumFailure(PremiumIssue.Configuration)
    }

    private fun requireCommercial() {
        if (!config.managementReady) throw PremiumFailure(PremiumIssue.Configuration)
    }

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: PremiumFailure) {
                throw failure
            } catch (_: InvalidInstallationKey) {
                clearInvalidKey()
                clear()
                registered = ""
                throw PremiumFailure(PremiumIssue.Unauthorized)
            } catch (_: Exception) {
                throw PremiumFailure(PremiumIssue.Configuration)
            }
        }
    }

    private data class Lease(val cache: CachedGrant, val grant: SignedAccess, val refreshAt: Long)

    private companion object {
        const val GRANT = "grant"
        const val PENDING = "mutation"
        const val CODE = "unread_code"
    }
}

internal data class RecoveryOutput(
    val code: String? = null, val challenge: String? = null, val challengeSeconds: Long = 0, val pending: Boolean = false,
)
