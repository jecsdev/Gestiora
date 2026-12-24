package com.jecsdev.gestiora.billing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import com.jecsdev.gestiora.presentation.ui.PremiumAccountControls
import com.jecsdev.gestiora.presentation.ui.PremiumActionIssue
import com.jecsdev.gestiora.presentation.ui.PremiumActionValue
import com.jecsdev.gestiora.presentation.ui.PremiumDevice
import kotlinx.coroutines.CancellationException

internal fun premiumAccountControls(context: Context, billing: PlayPremiumBilling): PremiumAccountControls {
    val remote = billing.remote
    return PremiumAccountControls(
        commercialAvailable = remote.available,
        managementAvailable = remote.config.managementReady,
        activateReview = { code -> action { remote.activateReview(code); PremiumActionValue() } },
        installation = { action { PremiumActionValue(installation = remote.recoveryInstallation()) } },
        devices = { action { PremiumActionValue(devices = remote.devices().map { PremiumDevice(it.installationId, it.authorizedAt, it.manager) }) } },
        restore = { pairing, evidence, replace ->
            action { billing.restoreWithAuthorization(if (pairing) "pairing" else "code", evidence, replace).toUi() }
        },
        approve = { id -> action {
            if (!ID.matches(id)) throw PremiumFailure(PremiumIssue.InvalidCode)
            remote.mutate(DeviceRequest("pair", targetInstallation = id)).toUi()
        } },
        rotateCode = { action { remote.mutate(DeviceRequest("rotate_code")).toUi() } },
        revokeCode = { action { remote.mutate(DeviceRequest("revoke_code")).toUi() } },
        revokeDevice = { id -> action { remote.revokeDevice(id); PremiumActionValue() } },
        retry = { action { remote.retryMutation().toUi() } },
        pending = { action { remote.pendingStatus().toUi() } },
        dismissCode = { action { remote.dismissCode(); PremiumActionValue() } },
        showProtectionPrompt = billing.showProtectionPrompt,
        dismissProtectionPrompt = billing::dismissProtectionPrompt,
        copy = { value ->
            val clip = ClipData.newPlainText("Gestiora", value)
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        },
    )
}

private suspend fun action(block: suspend () -> PremiumActionValue): PremiumActionValue = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: PremiumFailure) {
    PremiumActionValue(issue = PremiumActionIssue.valueOf(failure.issue.name))
}

private fun RecoveryOutput.toUi(): PremiumActionValue =
    PremiumActionValue(code = code, challenge = challenge, challengeSeconds = challengeSeconds, pending = pending)
