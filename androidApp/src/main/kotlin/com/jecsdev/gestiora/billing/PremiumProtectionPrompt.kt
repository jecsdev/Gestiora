package com.jecsdev.gestiora.billing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** Optional UX state. A write failure must never prevent purchase verification or access. */
internal class PremiumProtectionPrompt(private val vault: PremiumVault) {
    @Serializable
    private data class Checkout(
        val startedAt: Long,
        val bindingHash: String,
        val candidateHash: String? = null,
    )

    private var stored = runCatching { vault.read(KEY) }.getOrNull()
    private val offered = MutableStateFlow(stored == OFFERED)
    val visible = offered.asStateFlow()

    fun begin(binding: String, startedAt: Long): Boolean {
        val state = stored
        if (state == OFFERED || state == DISMISSED) return false
        return save(Checkout(startedAt, fingerprint(binding)))
    }

    fun recordCandidate(token: String, binding: String?, purchasedAt: Long) {
        val checkout = checkout() ?: return
        if (checkout.candidateHash != null || binding == null ||
            fingerprint(binding) != checkout.bindingHash ||
            purchasedAt < checkout.startedAt - CLOCK_TOLERANCE_MILLIS
        ) return
        save(checkout.copy(candidateHash = fingerprint(token)))
    }

    fun matches(token: String): Boolean = checkout()?.candidateHash == fingerprint(token)

    fun verified(token: String) {
        if (matches(token) && write(OFFERED)) offered.value = true
    }

    fun abandonUnidentifiedCheckout() {
        val checkout = checkout() ?: return
        if (checkout.candidateHash == null) write(null)
    }

    fun dismiss(): Boolean {
        if (!offered.value || !write(DISMISSED)) return false
        offered.value = false
        return true
    }

    private fun checkout(): Checkout? =
        runCatching { stored?.let { premiumJson.decodeFromString<Checkout>(it) } }.getOrNull()

    private fun save(checkout: Checkout) = write(premiumJson.encodeToString(checkout))

    private fun write(value: String?): Boolean = runCatching {
        vault.write(KEY, value)
        stored = value
    }.isSuccess

    private fun fingerprint(value: String) = hash(value.encodeToByteArray())

    private companion object {
        const val KEY = "protection_prompt"
        const val OFFERED = "offered"
        const val DISMISSED = "dismissed"
        const val CLOCK_TOLERANCE_MILLIS = 60_000L
    }
}
