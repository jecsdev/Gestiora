package com.jecsdev.gestiora.presentation.ui

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.StateFlow

enum class PremiumActionIssue { Unavailable, Configuration, Integrity, Unauthorized, InvalidCode, Conflict, Expired, Rejected }

data class PremiumDevice(val installationId: String, val authorizedAt: Long, val manager: Boolean = true)

data class PremiumActionValue(
    val issue: PremiumActionIssue? = null,
    val installation: String? = null,
    val devices: List<PremiumDevice>? = null,
    val code: String? = null,
    val challenge: String? = null,
    val challengeSeconds: Long = 0,
    val pending: Boolean = false,
)

class PremiumAccountControls(
    val commercialAvailable: Boolean,
    val managementAvailable: Boolean,
    val activateReview: suspend (String) -> PremiumActionValue,
    val installation: suspend () -> PremiumActionValue,
    val devices: suspend () -> PremiumActionValue,
    val restore: suspend (pairing: Boolean, evidence: String, replace: String?) -> PremiumActionValue,
    val approve: suspend (String) -> PremiumActionValue,
    val rotateCode: suspend () -> PremiumActionValue,
    val revokeCode: suspend () -> PremiumActionValue,
    val revokeDevice: suspend (String) -> PremiumActionValue,
    val retry: suspend () -> PremiumActionValue,
    val pending: suspend () -> PremiumActionValue,
    val dismissCode: suspend () -> PremiumActionValue,
    val copy: (String) -> Unit,
    val showProtectionPrompt: StateFlow<Boolean>? = null,
    val dismissProtectionPrompt: () -> Boolean = { false },
)

internal val LocalPremiumAccount = staticCompositionLocalOf<PremiumAccountControls?> { null }
