package com.jecsdev.gestiora.presentation.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.jecsdev.gestiora.domain.repository.BillingState
import com.jecsdev.gestiora.domain.repository.SubscriptionPlan

class PremiumBillingControls(
    val state: BillingState,
    val buy: (SubscriptionPlan) -> Unit,
    val restore: () -> Unit,
    val retry: () -> Unit,
    val manage: () -> Unit,
    val hasAccess: () -> Boolean,
)

internal val LocalPremiumBilling = staticCompositionLocalOf<PremiumBillingControls?> { null }
