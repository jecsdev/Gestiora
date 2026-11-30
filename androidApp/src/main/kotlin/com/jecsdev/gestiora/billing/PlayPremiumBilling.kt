package com.jecsdev.gestiora.billing

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import com.android.billingclient.api.*
import com.jecsdev.gestiora.domain.repository.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

internal class PlayPremiumBilling(
    context: Context,
    private val verification: PurchaseVerification,
    private val developmentPreview: Boolean,
) : BillingRepository, PremiumRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val state = MutableStateFlow(BillingState(availability = BillingAvailability.Loading))
    override val billingState = state.asStateFlow()
    private val preview = PremiumEntitlement(EntitlementSource.DevelopmentPreview, Long.MAX_VALUE)
    private val access = MutableStateFlow<PremiumEntitlement?>(preview.takeIf { developmentPreview })
    override val entitlement = access.asStateFlow()
    @Volatile private var lease: Lease? = null
    private var expiration: Job? = null
    private var catalog = emptyList<PlayPlan>()
    private val acknowledgedTokens = mutableSetOf<String>()
    private var buying = false
    private var refreshJob: Job? = null

    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            scope.launch {
                buying = false
                lock.withLock {
                    when (result.responseCode) {
                        BillingClient.BillingResponseCode.OK -> reconcile(purchases.orEmpty(), emptyState = PurchaseState.Error)
                        BillingClient.BillingResponseCode.USER_CANCELED -> purchase(PurchaseState.Cancelled)
                        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> synchronize(restore = true)
                        else -> purchase(PurchaseState.Error)
                    }
                }
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().enablePrepaidPlans().build())
        .enableAutoServiceReconnection()
        .build()

    override fun hasAccess(): Boolean {
        val current = lease
        return canUsePremium(developmentPreview, current?.entitlement,
            current?.let { SystemClock.elapsedRealtime() - it.issuedAt } ?: 0)
    }

    override fun refresh(restore: Boolean) {
        if (buying || refreshJob?.isActive == true) return
        refreshJob = scope.launch { lock.withLock { synchronize(restore) } }
    }

    fun purchase(activity: Activity, plan: SubscriptionPlan) {
        if (!verification.available || developmentPreview || buying || refreshJob?.isActive == true ||
            state.value.availability != BillingAvailability.Available ||
            state.value.purchase.blocksCheckout
        ) return
        if (!client.isReady) {
            purchase(PurchaseState.Error)
            refresh()
            return
        }
        val offer = catalog.firstOrNull { it.plan == plan } ?: return
        val params = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(offer.product).setOfferToken(offer.token).build()
        buying = true
        purchase(PurchaseState.Buying)
        val result = client.launchBillingFlow(activity, BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(params)).build())
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            buying = false
            if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) refresh(restore = true)
            else purchase(if (result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED) PurchaseState.Cancelled else PurchaseState.Error)
        }
    }

    private suspend fun synchronize(restore: Boolean) {
        if (restore) purchase(PurchaseState.Restoring)
        try {
            withTimeout(20_000) {
                val setup = connect()
                if (setup != BillingClient.BillingResponseCode.OK) {
                    updateCatalog(if (setup in unavailableCodes) BillingAvailability.Unavailable else BillingAvailability.Error)
                    if (restore) purchase(PurchaseState.Error)
                    return@withTimeout
                }
                val (ownedResult, purchases) = ownedPurchases()
                if (ownedResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    val empty = if (restore) PurchaseState.NothingToRestore else state.value.purchase
                        .takeIf { it == PurchaseState.Cancelled || it == PurchaseState.Error } ?: PurchaseState.Idle
                    reconcile(purchases, empty)
                } else if (restore) purchase(PurchaseState.Error)
                val (result, products) = products()
                val plans = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    products.filter { it.productId == PREMIUM_PRODUCT_ID }.flatMap(::mapPlans)
                } else emptyList()
                val availability = when {
                    plans.isNotEmpty() -> BillingAvailability.Available
                    result.responseCode == BillingClient.BillingResponseCode.OK || result.responseCode in unavailableCodes -> BillingAvailability.Unavailable
                    else -> BillingAvailability.Error
                }
                updateCatalog(availability, plans)
            }
        } catch (_: TimeoutCancellationException) {
            updateCatalog(BillingAvailability.Error)
            purchase(PurchaseState.Error)
        }
    }

    private fun updateCatalog(availability: BillingAvailability, plans: List<PlayPlan> = emptyList()) {
        catalog = plans
        state.value = state.value.copy(availability = availability, plans = plans.map { it.plan },
            canPurchase = verification.available && !developmentPreview && availability == BillingAvailability.Available)
    }

    private suspend fun reconcile(purchases: List<Purchase>, emptyState: PurchaseState) {
        val relevant = purchases.filter { PREMIUM_PRODUCT_ID in it.products && !it.isSuspended }
            .mapNotNull { purchase ->
                val phase = when (purchase.purchaseState) {
                    Purchase.PurchaseState.PURCHASED -> SubscriptionPurchase.Phase.Purchased
                    Purchase.PurchaseState.PENDING -> SubscriptionPurchase.Phase.Pending
                    else -> return@mapNotNull null
                }
                SubscriptionPurchase(purchase.purchaseToken, phase,
                    purchase.isAcknowledged || purchase.purchaseToken in acknowledgedTokens)
            }
        val resolution = resolvePremiumPurchases(relevant, emptyState) { proof ->
            withTimeoutOrNull(10_000) {
                try {
                    verification.verify(proof)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    PurchaseVerificationResult.Unavailable
                }
            } ?: PurchaseVerificationResult.Unavailable
        }
        activate(resolution.entitlement)
        purchase(resolution.state)
        resolution.acknowledgementToken?.let { token ->
            if (acknowledge(token)) acknowledgedTokens += token
        }
    }

    private fun activate(value: PremiumEntitlement?) {
        expiration?.cancel()
        lease = value?.let { Lease(it, SystemClock.elapsedRealtime()) }
        access.value = value ?: preview.takeIf { developmentPreview }
        expiration = value?.let {
            scope.launch {
                delay(it.validForMillis)
                lease = null
                access.value = preview.takeIf { developmentPreview }
                if (state.value.purchase == PurchaseState.Active) purchase(PurchaseState.Idle)
            }
        }
    }

    private fun purchase(value: PurchaseState) {
        state.value = state.value.copy(purchase = value)
    }

    private suspend fun connect(): Int {
        if (client.isReady) return BillingClient.BillingResponseCode.OK
        return suspendCancellableCoroutine { continuation ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    continuation.resume(result.responseCode)
                }
                override fun onBillingServiceDisconnected() = Unit
            })
        }
    }

    private suspend fun products(): Pair<BillingResult, List<ProductDetails>> = suspendCancellableCoroutine { continuation ->
        val product = QueryProductDetailsParams.Product.newBuilder().setProductId(PREMIUM_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.SUBS).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()) { result, details ->
            continuation.resume(result to details.productDetailsList)
        }
    }

    private suspend fun ownedPurchases(): Pair<BillingResult, List<Purchase>> = suspendCancellableCoroutine { continuation ->
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, purchases ->
            continuation.resume(result to purchases)
        }
    }

    private suspend fun acknowledge(token: String): Boolean =
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { continuation ->
                client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()) { result ->
                    continuation.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }
            }
        } ?: false

    private data class Lease(val entitlement: PremiumEntitlement, val issuedAt: Long)

    private companion object {
        val unavailableCodes = setOf(BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
            BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED, BillingClient.BillingResponseCode.ITEM_UNAVAILABLE)
    }
}

internal data class PlayPlan(val plan: SubscriptionPlan, val product: ProductDetails, val token: String)

internal fun mapPlans(product: ProductDetails): List<PlayPlan> =
    product.subscriptionOfferDetails.orEmpty().mapNotNull { offer ->
        val phases = offer.pricingPhases.pricingPhaseList
        val phase = phases.lastOrNull() ?: return@mapNotNull null
        if (phases.size > 1 && (offer.basePlanId != "monthly" || offer.offerId == null)) return@mapNotNull null
        val plan = mapSubscriptionPlan(offer.basePlanId, offer.offerId, phase.billingPeriod,
            phase.recurrenceMode == ProductDetails.RecurrenceMode.INFINITE_RECURRING,
            phase.recurrenceMode == ProductDetails.RecurrenceMode.NON_RECURRING,
            phase.formattedPrice, phase.priceCurrencyCode, phase.priceAmountMicros) ?: return@mapNotNull null
        val intro = phases.dropLast(1).map {
            SubscriptionPricePhase(it.formattedPrice, it.billingPeriod, it.billingCycleCount.coerceAtLeast(1))
        }
        PlayPlan(plan.copy(introductoryPhases = intro), product, offer.offerToken)
    }.sortedWith(compareBy<PlayPlan> { !it.plan.autoRenews }.thenBy { it.plan.months }
        .thenBy { it.plan.offerId != null }.thenBy { it.plan.offerId })
