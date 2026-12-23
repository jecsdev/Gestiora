package com.jecsdev.gestiora.billing

import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.*
import com.jecsdev.gestiora.BuildConfig
import com.jecsdev.gestiora.domain.repository.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

internal class PlayPremiumBilling(
    context: Context,
    val remote: RemotePremium,
    private val developmentPreview: Boolean,
    private val protectionPrompt: PremiumProtectionPrompt,
) : BillingRepository, PremiumRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private val state = MutableStateFlow(BillingState(availability = BillingAvailability.Loading))
    override val billingState = state.asStateFlow()
    override val entitlement = remote.entitlement
    val showProtectionPrompt = combine(protectionPrompt.visible, entitlement) { offered, grant ->
        offered && grant?.source == EntitlementSource.VerifiedPurchase && remote.hasAccess()
    }.stateIn(scope, SharingStarted.Eagerly, false)
    private var catalog = emptyList<PlayPlan>()
    private var buying = false
    private var checkoutLaunched = false
    private var awaitingProtectionCandidate = false
    private var checkoutRecovery: Job? = null
    private var refreshJob: Job? = null
    private var lastVerifyAt = -1L
    private var entitlementRefreshJob: Job? = null

    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            scope.launch {
                lock.withLock {
                    buying = false
                    checkoutLaunched = false
                    if (awaitingProtectionCandidate) {
                        awaitingProtectionCandidate = false
                        if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                            purchases.orEmpty().filter { purchase ->
                                PREMIUM_PRODUCT_ID in purchase.products && !purchase.isSuspended &&
                                    purchase.purchaseState in setOf(Purchase.PurchaseState.PURCHASED, Purchase.PurchaseState.PENDING)
                            }.singleOrNull()?.let { purchase ->
                                protectionPrompt.recordCandidate(purchase.purchaseToken,
                                    purchase.accountIdentifiers?.obfuscatedAccountId, purchase.purchaseTime)
                            }
                        }
                        protectionPrompt.abandonUnidentifiedCheckout()
                    }
                    when (result.responseCode) {
                        BillingClient.BillingResponseCode.OK -> reconcile(purchases.orEmpty(), PurchaseState.Error, verify = true)
                        BillingClient.BillingResponseCode.USER_CANCELED -> update(PurchaseState.Cancelled)
                        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> synchronize(restore = true)
                        else -> update(PurchaseState.Error)
                    }
                }
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().enablePrepaidPlans().build())
        .enableAutoServiceReconnection()
        .build()

    fun dismissProtectionPrompt(): Boolean = protectionPrompt.dismiss()

    override fun hasAccess() = developmentPreview || remote.hasAccess()
    override fun hasAccess(scope: PremiumScope) = developmentPreview || remote.hasAccess(scope)

    override fun refresh(restore: Boolean) {
        if (buying) {
            if (!restore && checkoutLaunched && checkoutRecovery?.isActive != true) {
                checkoutRecovery = scope.launch {
                    // The foreground callback normally follows Play's result. Recover if Play lost that result.
                    delay(1_500)
                    lock.withLock {
                        if (!checkoutLaunched) return@withLock
                        checkoutLaunched = false
                        awaitingProtectionCandidate = false
                        protectionPrompt.abandonUnidentifiedCheckout()
                        buying = false
                        synchronize(restore = false)
                    }
                }
            }
            return
        }
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch { lock.withLock { synchronize(restore) } }
    }

    fun reconnected() {
        scope.launch {
            refreshJob?.join()
            if (remote.hasAccess()) {
                refreshEntitlement(reconnected = true)
            } else if (remote.available && !buying && state.value.purchase in setOf(
                    PurchaseState.VerificationUnavailable, PurchaseState.Error, PurchaseState.IntegrityError,
                )
            ) {
                // A fresh installation has no cached grant for /refresh. Query Play again.
                lastVerifyAt = -1L
                refresh(restore = false)
            }
        }
    }

    fun refreshEntitlement(reconnected: Boolean = false) {
        scope.launch {
            if (entitlementRefreshJob?.isActive != true) {
                entitlementRefreshJob = launch { catchIssue { remote.reconcile(reconnected = reconnected) } }
            }
        }
    }

    fun purchase(activity: Activity, plan: SubscriptionPlan) {
        if (!state.value.canPurchase || buying || refreshJob?.isActive == true || state.value.purchase.blocksCheckout) return
        val offer = catalog.firstOrNull { it.plan == plan } ?: return
        buying = true
        update(PurchaseState.Buying)
        scope.launch {
            lock.withLock {
                try {
                    val purchases = loadOwnedPurchases()
                    val relevant = purchases.filter { PREMIUM_PRODUCT_ID in it.products }
                    if (relevant.isNotEmpty()) {
                        reconcile(relevant, PurchaseState.Idle, verify = true, allowProtectionPrompt = false)
                        return@withLock
                    }
                    val binding = remote.prepare()
                    if (activity.isFinishing || activity.isDestroyed ||
                        !activity.lifecycleIsResumed() || !client.isReady
                    ) throw PremiumFailure(PremiumIssue.Unavailable)
                    val params = BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(offer.product).setOfferToken(offer.token).build()
                    awaitingProtectionCandidate = protectionPrompt.begin(binding, System.currentTimeMillis())
                    val result = try {
                        client.launchBillingFlow(activity, BillingFlowParams.newBuilder()
                            .setObfuscatedAccountId(binding).setProductDetailsParamsList(listOf(params)).build())
                    } catch (failure: Exception) {
                        awaitingProtectionCandidate = false
                        protectionPrompt.abandonUnidentifiedCheckout()
                        throw failure
                    }
                    if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                        awaitingProtectionCandidate = false
                        protectionPrompt.abandonUnidentifiedCheckout()
                    }
                    when (result.responseCode) {
                        BillingClient.BillingResponseCode.OK -> {
                            checkoutLaunched = true
                            return@launch
                        }
                        BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> synchronize(restore = true)
                        BillingClient.BillingResponseCode.USER_CANCELED -> update(PurchaseState.Cancelled)
                        else -> update(PurchaseState.Error)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: PremiumFailure) {
                    update(issueState(failure.issue))
                } catch (_: Exception) {
                    update(PurchaseState.Error)
                } finally {
                    if (state.value.purchase != PurchaseState.Buying) buying = false
                }
            }
        }
    }

    suspend fun restoreWithAuthorization(type: String, evidence: String, replace: String?): RecoveryOutput = lock.withLock {
        if (!ID.matches(evidence) || (replace != null && !ID.matches(replace))) throw PremiumFailure(PremiumIssue.InvalidCode)
        if (buying) throw PremiumFailure(PremiumIssue.Conflict)
        val owned = loadOwnedPurchases().filter {
            PREMIUM_PRODUCT_ID in it.products && !it.isSuspended && it.purchaseState == Purchase.PurchaseState.PURCHASED
        }
        val purchase = owned.maxByOrNull { it.purchaseTime } ?: throw PremiumFailure(PremiumIssue.Expired)
        val authorization = if (type == "code") RecoveryAuthorization(type, code = evidence)
            else RecoveryAuthorization("pairing", challenge = evidence)
        remote.mutate(DeviceRequest("restore", purchaseToken = purchase.purchaseToken, replaceInstallation = replace,
            authorization = authorization)).also { update(PurchaseState.Active) }
    }

    private suspend fun synchronize(restore: Boolean) {
        if (restore) update(PurchaseState.Restoring)
        try {
            catchIssue { remote.initialize(); remote.reconcile(force = restore) }
            val setup = withTimeoutOrNull(15_000) { connect() }
            if (BuildConfig.FLAVOR == "licenseTest") {
                Log.i(CATALOG_LOG_TAG, "setup response=${setup ?: "timeout"}")
            }
            if (setup != BillingClient.BillingResponseCode.OK) {
                updateCatalog(if (setup in unavailableCodes) BillingAvailability.Unavailable else BillingAvailability.Error)
                if (restore || !remote.hasAccess()) update(PurchaseState.Error)
                return
            }
            val owned = withTimeoutOrNull(8_000) { ownedPurchases() }
            if (owned?.first?.responseCode == BillingClient.BillingResponseCode.OK) {
                val now = android.os.SystemClock.elapsedRealtime()
                val relevant = owned.second.filter { PREMIUM_PRODUCT_ID in it.products }
                val trackingPurchase = !restore && relevant.any {
                    !it.isSuspended && it.purchaseState == Purchase.PurchaseState.PURCHASED &&
                        protectionPrompt.matches(it.purchaseToken)
                }
                val shouldVerify = restore || (remote.available &&
                    (lastVerifyAt < 0 || now - lastVerifyAt >= 60_000) &&
                    (trackingPurchase || !remote.hasAccess() || relevant.any { !it.isAcknowledged }))
                val empty = when {
                    restore -> PurchaseState.NothingToRestore
                    state.value.purchase == PurchaseState.Active -> PurchaseState.Expired
                    state.value.purchase in setOf(PurchaseState.Cancelled, PurchaseState.Error, PurchaseState.Expired) -> state.value.purchase
                    else -> PurchaseState.Idle
                }
                reconcile(relevant, empty, verify = shouldVerify, allowProtectionPrompt = !restore)
            } else {
                update(PurchaseState.Error)
            }
            val (result, products) = withTimeoutOrNull(8_000) { products() }
                ?: (BillingResult.newBuilder().setResponseCode(BillingClient.BillingResponseCode.ERROR).build() to emptyList())
            val plans = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                products.filter { it.productId == PREMIUM_PRODUCT_ID }.flatMap(::mapPlans)
            } else emptyList()
            val availability = when {
                plans.isNotEmpty() -> BillingAvailability.Available
                result.responseCode == BillingClient.BillingResponseCode.OK || result.responseCode in unavailableCodes -> BillingAvailability.Unavailable
                else -> BillingAvailability.Error
            }
            if (BuildConfig.FLAVOR == "licenseTest") {
                val planIds = plans.map { it.plan.basePlanId }.distinct()
                Log.i(CATALOG_LOG_TAG, "catalog availability=$availability acceptedPlanIds=$planIds")
            }
            updateCatalog(availability, plans, owned?.first?.responseCode == BillingClient.BillingResponseCode.OK)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            updateCatalog(BillingAvailability.Error)
            update(PurchaseState.Error)
        }
    }

    private suspend fun reconcile(
        purchases: List<Purchase>, emptyState: PurchaseState, verify: Boolean, allowProtectionPrompt: Boolean = true,
    ) {
        val records = purchases.filter { PREMIUM_PRODUCT_ID in it.products }
        val relevant = records.filterNot { it.isSuspended }.sortedByDescending { it.purchaseTime }.mapNotNull { purchase ->
            val phase = when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> SubscriptionPurchase.Phase.Purchased
                Purchase.PurchaseState.PENDING -> SubscriptionPurchase.Phase.Pending
                else -> return@mapNotNull null
            }
            SubscriptionPurchase(purchase.purchaseToken, phase)
        }
        val result = if (verify) {
            if (relevant.any { it.phase == SubscriptionPurchase.Phase.Purchased }) {
                update(PurchaseState.Verifying)
                lastVerifyAt = android.os.SystemClock.elapsedRealtime()
            }
            resolvePremiumPurchases(relevant, emptyState) { proof ->
                try {
                    remote.verify(proof).also { result ->
                        if (allowProtectionPrompt && result is PurchaseVerificationResult.Verified &&
                            result.entitlement.source == EntitlementSource.VerifiedPurchase && result.entitlement.isActive(0)
                        ) protectionPrompt.verified(proof.token)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    PurchaseVerificationResult.Unavailable
                }
            }
        } else when {
            relevant.any { it.phase == SubscriptionPurchase.Phase.Pending } -> PurchaseState.Pending
            remote.hasAccess() -> PurchaseState.Active
            relevant.isNotEmpty() -> state.value.purchase.takeIf { it.blocksCheckout } ?: PurchaseState.VerificationUnavailable
            else -> emptyState
        }
        if (result in setOf(PurchaseState.Expired, PurchaseState.Rejected, PurchaseState.RestoreRequired)) {
            catchIssue { remote.reconcile(force = true) }
        }
        update(if (remote.hasAccess() && result in setOf(PurchaseState.Idle, PurchaseState.NothingToRestore)) PurchaseState.Active else result)
    }

    private fun updateCatalog(availability: BillingAvailability, plans: List<PlayPlan> = emptyList(), ownedChecked: Boolean = false) {
        catalog = plans
        state.value = state.value.copy(availability = availability, plans = plans.map { it.plan },
            canPurchase = remote.config.checkoutReady && !developmentPreview && ownedChecked && availability == BillingAvailability.Available)
    }

    private fun update(value: PurchaseState) {
        state.value = state.value.copy(purchase = value)
    }

    private suspend fun loadOwnedPurchases(): List<Purchase> = withTimeoutOrNull(15_000) {
        if (connect() != BillingClient.BillingResponseCode.OK) throw PremiumFailure(PremiumIssue.Unavailable)
        val (result, owned) = ownedPurchases()
        if (result.responseCode != BillingClient.BillingResponseCode.OK) throw PremiumFailure(PremiumIssue.Unavailable)
        owned
    } ?: throw PremiumFailure(PremiumIssue.Unavailable)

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
            if (BuildConfig.FLAVOR == "licenseTest") {
                val offers = details.productDetailsList.flatMap { it.subscriptionOfferDetails.orEmpty() }
                val returnedPlanIds = offers.map { it.basePlanId }.distinct()
                val unfetchedStatuses = details.unfetchedProductList.map { it.statusCode }
                Log.i(CATALOG_LOG_TAG, "products response=${result.responseCode} " +
                    "returnedPlanIds=$returnedPlanIds unfetchedStatuses=$unfetchedStatuses")
            }
            continuation.resume(result to details.productDetailsList)
        }
    }

    private suspend fun ownedPurchases(): Pair<BillingResult, List<Purchase>> = suspendCancellableCoroutine { continuation ->
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, purchases ->
            continuation.resume(result to purchases)
        }
    }

    private suspend fun catchIssue(block: suspend () -> Unit) {
        try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: PremiumFailure) { }
    }

    private fun issueState(issue: PremiumIssue) = when (issue) {
        PremiumIssue.Integrity -> PurchaseState.IntegrityError
        PremiumIssue.Unauthorized -> PurchaseState.RestoreRequired
        PremiumIssue.Configuration, PremiumIssue.Unavailable -> PurchaseState.VerificationUnavailable
        else -> PurchaseState.Error
    }

    private companion object {
        const val CATALOG_LOG_TAG = "GestioraPlayCatalog"
        val unavailableCodes = setOf(BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
            BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED, BillingClient.BillingResponseCode.ITEM_UNAVAILABLE)
    }
}

private fun Activity.lifecycleIsResumed(): Boolean =
    (this as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED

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
