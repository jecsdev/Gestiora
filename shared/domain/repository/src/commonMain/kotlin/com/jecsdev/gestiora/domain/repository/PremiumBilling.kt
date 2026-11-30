package com.jecsdev.gestiora.domain.repository

import kotlinx.coroutines.flow.StateFlow

const val PREMIUM_PRODUCT_ID = "gestiora_premium"

enum class BillingAvailability { Loading, Available, Unavailable, Error }
enum class PurchaseState {
    Idle, Buying, Restoring, Verifying, Pending, Cancelled, VerificationUnavailable, Rejected,
    Active, NothingToRestore, RestoreRequired, Expired, IntegrityError, Error,
}
enum class EntitlementSource { VerifiedPurchase, DevelopmentPreview, AuthorizedReview }

enum class PremiumScope(val claim: String) {
    AdvancedRecords("advanced_records"), AdvancedStatistics("advanced_statistics"),
    Journal("journal"), PdfExport("pdf_export"), ClinicalAttachments("clinical_attachments"),
}

data class PremiumEntitlement(
    val source: EntitlementSource,
    val validForMillis: Long,
    val scopes: Set<PremiumScope> = emptySet(),
) {
    fun isActive(elapsedMillis: Long): Boolean = elapsedMillis in 0 until validForMillis
}

fun canUsePremium(developmentPreview: Boolean, purchase: PremiumEntitlement?, elapsedMillis: Long): Boolean =
    developmentPreview || (purchase != null && purchase.source != EntitlementSource.DevelopmentPreview &&
        purchase.isActive(elapsedMillis))

data class SubscriptionPricePhase(val formattedPrice: String, val period: String, val cycles: Int)

data class SubscriptionPlan(
    val basePlanId: String,
    val offerId: String?,
    val period: String,
    val autoRenews: Boolean,
    val formattedPrice: String,
    val currency: String,
    val micros: Long,
    val introductoryPhases: List<SubscriptionPricePhase> = emptyList(),
) {
    val months: Int? get() = Regex("P([1-9][0-9]*)M").matchEntire(period)?.groupValues?.get(1)?.toIntOrNull()
}

fun prepaidSavings(monthly: SubscriptionPlan?, prepaid: SubscriptionPlan): Long? {
    val months = prepaid.months ?: return null
    if (monthly == null || !monthly.autoRenews || monthly.period != "P1M" ||
        prepaid.autoRenews || monthly.offerId != null || prepaid.offerId != null || monthly.currency != prepaid.currency || monthly.micros > Long.MAX_VALUE / months
    ) return null
    return (monthly.micros * months - prepaid.micros).takeIf { it > 0 }
}

data class BillingState(
    val availability: BillingAvailability = BillingAvailability.Unavailable,
    val plans: List<SubscriptionPlan> = emptyList(),
    val purchase: PurchaseState = PurchaseState.Idle,
    val canPurchase: Boolean = false,
)

val PurchaseState.blocksCheckout: Boolean get() = when (this) {
    PurchaseState.Buying, PurchaseState.Restoring, PurchaseState.Pending, PurchaseState.Active,
    PurchaseState.VerificationUnavailable, PurchaseState.Rejected, PurchaseState.Verifying,
    PurchaseState.RestoreRequired, PurchaseState.IntegrityError -> true
    else -> false
}

fun mapSubscriptionPlan(
    basePlanId: String, offerId: String?, period: String, autoRenews: Boolean, nonRecurring: Boolean,
    formattedPrice: String, currency: String, micros: Long,
): SubscriptionPlan? {
    val predefined = when (basePlanId) {
        "monthly" -> autoRenews && period == "P1M"
        "prepaid-1m", "prepaid-2m", "prepaid-3m", "prepaid-4m", "prepaid-6m", "prepaid-8m" ->
            nonRecurring && period == "P" + basePlanId.removePrefix("prepaid-").uppercase()
        else -> false
    }
    if (!predefined || micros <= 0 || formattedPrice.isBlank() || currency.length != 3) return null
    return SubscriptionPlan(basePlanId, offerId, period, autoRenews, formattedPrice, currency, micros)
}

interface BillingRepository {
    val billingState: StateFlow<BillingState>
    fun refresh(restore: Boolean = false)
}

interface PremiumRepository {
    val entitlement: StateFlow<PremiumEntitlement?>
    fun hasAccess(): Boolean
    fun hasAccess(scope: PremiumScope): Boolean
}

data class PurchaseProof(val productId: String, val token: String)

sealed interface PurchaseVerificationResult {
    data class Verified(val entitlement: PremiumEntitlement) : PurchaseVerificationResult
    data object Rejected : PurchaseVerificationResult
    data object Unavailable : PurchaseVerificationResult
    data object RestoreRequired : PurchaseVerificationResult
    data object Expired : PurchaseVerificationResult
    data object IntegrityError : PurchaseVerificationResult
}

interface PurchaseVerification {
    val available: Boolean
    suspend fun verify(proof: PurchaseProof): PurchaseVerificationResult
}

object UnavailablePurchaseVerification : PurchaseVerification {
    override val available = false
    override suspend fun verify(proof: PurchaseProof) = PurchaseVerificationResult.Unavailable
}
