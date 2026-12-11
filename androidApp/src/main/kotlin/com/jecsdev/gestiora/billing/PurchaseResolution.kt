package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.domain.repository.*

internal data class SubscriptionPurchase(val token: String, val phase: Phase) {
    enum class Phase { Purchased, Pending }
}

internal suspend fun resolvePremiumPurchases(
    purchases: List<SubscriptionPurchase>,
    emptyState: PurchaseState,
    verify: suspend (PurchaseProof) -> PurchaseVerificationResult,
): PurchaseState {
    val completed = purchases.filter { it.phase == SubscriptionPurchase.Phase.Purchased }.distinctBy { it.token }
    var status = emptyState
    val pending = purchases.any { it.phase == SubscriptionPurchase.Phase.Pending }
    for (purchase in completed) {
        val candidate = when (val result = verify(PurchaseProof(PREMIUM_PRODUCT_ID, purchase.token))) {
            is PurchaseVerificationResult.Verified -> {
                if (result.entitlement.source == EntitlementSource.VerifiedPurchase && result.entitlement.isActive(0)) {
                    return if (pending) PurchaseState.Pending else PurchaseState.Active
                }
                PurchaseState.Rejected
            }
            PurchaseVerificationResult.Rejected -> PurchaseState.Rejected
            PurchaseVerificationResult.Unavailable -> PurchaseState.VerificationUnavailable
            PurchaseVerificationResult.RestoreRequired -> PurchaseState.RestoreRequired
            PurchaseVerificationResult.Expired -> PurchaseState.Expired
            PurchaseVerificationResult.IntegrityError -> PurchaseState.IntegrityError
        }
        if (priority(candidate) > priority(status)) status = candidate
    }
    if (pending &&
        (completed.isEmpty() || status == PurchaseState.Expired)
    ) return PurchaseState.Pending
    return status
}

private fun priority(state: PurchaseState): Int = when (state) {
    PurchaseState.VerificationUnavailable -> 5
    PurchaseState.IntegrityError -> 4
    PurchaseState.RestoreRequired -> 3
    PurchaseState.Rejected -> 2
    PurchaseState.Expired -> 1
    else -> 0
}
