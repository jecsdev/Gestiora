package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.domain.repository.EntitlementSource
import com.jecsdev.gestiora.domain.repository.PREMIUM_PRODUCT_ID
import com.jecsdev.gestiora.domain.repository.PremiumEntitlement
import com.jecsdev.gestiora.domain.repository.PurchaseProof
import com.jecsdev.gestiora.domain.repository.PurchaseState
import com.jecsdev.gestiora.domain.repository.PurchaseVerificationResult

internal data class SubscriptionPurchase(
    val token: String,
    val phase: Phase,
    val acknowledged: Boolean,
) {
    enum class Phase { Purchased, Pending }
}

internal data class PurchaseResolution(
    val state: PurchaseState,
    val entitlement: PremiumEntitlement? = null,
    val acknowledgementToken: String? = null,
)

internal suspend fun resolvePremiumPurchases(
    purchases: List<SubscriptionPurchase>,
    emptyState: PurchaseState,
    verify: suspend (PurchaseProof) -> PurchaseVerificationResult,
): PurchaseResolution {
    var status = emptyState
    val completed = purchases.filter { it.phase == SubscriptionPurchase.Phase.Purchased }.distinctBy { it.token }
    for (purchase in completed) {
        when (val result = verify(PurchaseProof(PREMIUM_PRODUCT_ID, purchase.token))) {
            is PurchaseVerificationResult.Verified -> {
                val entitlement = result.entitlement
                if (entitlement.source == EntitlementSource.VerifiedPurchase && entitlement.isActive(0)) {
                    return PurchaseResolution(PurchaseState.Active, entitlement,
                        purchase.token.takeUnless { purchase.acknowledged })
                }
                status = PurchaseState.Rejected
            }
            PurchaseVerificationResult.Rejected -> status = PurchaseState.Rejected
            PurchaseVerificationResult.Unavailable -> status = PurchaseState.VerificationUnavailable
        }
    }
    if (completed.isEmpty() && purchases.any { it.phase == SubscriptionPurchase.Phase.Pending }) {
        status = PurchaseState.Pending
    }
    return PurchaseResolution(status)
}
