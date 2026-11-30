package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.domain.repository.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class PremiumBillingTest {
    private val monthly = mapSubscriptionPlan("monthly", null, "P1M", true, false, "USD 3.99", "USD", 3_990_000)!!

    private fun prepaid(months: Int, micros: Long) =
        mapSubscriptionPlan("prepaid-" + months + "m", null, "P" + months + "M", false, true, "display price", "USD", micros)

    @Test fun onlySupportedPrepaidDurationsAreMapped() {
        assertEquals(listOf(1, 2, 3, 4, 6, 8), (1..9).mapNotNull { prepaid(it, 10_000_000)?.months })
        assertNull(mapSubscriptionPlan("prepaid-6m", null, "P4M", false, true, "price", "USD", 100))
        assertNull(mapSubscriptionPlan("monthly", null, "P1M", false, true, "price", "USD", 100))
    }

    @Test fun storeOfferPreservesIdentityAndLocalizedPrice() {
        val plan = mapSubscriptionPlan("prepaid-6m", "launch", "P6M", false, true, "19,99 EUR", "EUR", 19_990_000)!!
        assertEquals("launch", plan.offerId)
        assertEquals("19,99 EUR", plan.formattedPrice)
        assertEquals("EUR", plan.currency)
        assertEquals(19_990_000L, plan.micros)
    }

    @Test fun savingsCompareOnlyPricesInTheSameCurrency() {
        val plan = prepaid(6, 20_000_000)!!
        assertEquals(3_940_000L, prepaidSavings(monthly, plan))
        assertNull(prepaidSavings(monthly.copy(currency = "EUR"), plan))
        assertNull(prepaidSavings(monthly, prepaid(6, 24_000_000)!!))
        assertNull(prepaidSavings(null, plan))
    }

    @Test fun pendingAndExistingPurchasesCannotBePurchasedAgain() {
        for (state in listOf(PurchaseState.Pending, PurchaseState.Active, PurchaseState.Restoring,
            PurchaseState.Buying, PurchaseState.VerificationUnavailable, PurchaseState.Rejected)) {
            assertTrue(state.name, state.blocksCheckout)
        }
        assertFalse(PurchaseState.NothingToRestore.blocksCheckout)
        assertFalse(PurchaseState.Cancelled.blocksCheckout)
    }

    @Test fun accessRequiresVerifiedUnexpiredPurchaseOutsideInternalPreview() {
        val preview = PremiumEntitlement(EntitlementSource.DevelopmentPreview, Long.MAX_VALUE)
        val verified = PremiumEntitlement(EntitlementSource.VerifiedPurchase, 100)
        assertTrue(canUsePremium(true, null, 0))
        assertFalse(canUsePremium(false, null, 0))
        assertFalse(canUsePremium(false, preview, 0))
        assertTrue(canUsePremium(false, verified, 99))
        assertFalse(canUsePremium(false, verified, 100))
        assertFalse(canUsePremium(false, verified, -1))
    }

    @Test fun pendingAndEmptyRestoresNeverVerifyOrAcknowledge() = runBlocking {
        val pending = SubscriptionPurchase("test", SubscriptionPurchase.Phase.Pending, false)
        val queued = resolvePremiumPurchases(listOf(pending), PurchaseState.NothingToRestore) { error("Pending purchase verified") }
        assertEquals(PurchaseState.Pending, queued.state)
        assertNull(queued.entitlement)
        assertNull(queued.acknowledgementToken)
        val empty = resolvePremiumPurchases(emptyList(), PurchaseState.NothingToRestore) { error("No purchase to verify") }
        assertEquals(PurchaseState.NothingToRestore, empty.state)
    }

    @Test fun restorationOnlyGrantsAndAcknowledgesAfterVerification() = runBlocking {
        val purchase = SubscriptionPurchase("test", SubscriptionPurchase.Phase.Purchased, false)
        val unverified = resolvePremiumPurchases(listOf(purchase), PurchaseState.Idle) { PurchaseVerificationResult.Unavailable }
        assertEquals(PurchaseState.VerificationUnavailable, unverified.state)
        assertNull(unverified.entitlement)
        assertNull(unverified.acknowledgementToken)
        val valid = PremiumEntitlement(EntitlementSource.VerifiedPurchase, 100)
        var calls = 0
        val restored = resolvePremiumPurchases(listOf(purchase, purchase), PurchaseState.NothingToRestore) {
            calls++
            assertEquals(PREMIUM_PRODUCT_ID, it.productId)
            PurchaseVerificationResult.Verified(valid)
        }
        assertEquals(1, calls)
        assertEquals(PurchaseState.Active, restored.state)
        assertEquals(valid, restored.entitlement)
        assertEquals("test", restored.acknowledgementToken)
        val alreadyAcknowledged = resolvePremiumPurchases(listOf(purchase.copy(acknowledged = true)), PurchaseState.Idle) {
            PurchaseVerificationResult.Verified(valid)
        }
        assertNull(alreadyAcknowledged.acknowledgementToken)
    }
}
