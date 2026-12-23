package com.jecsdev.gestiora.presentation.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import gestiora.shared.presentation.ui.generated.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

@Composable
internal fun ReviewerAccessScreen(onBack: () -> Unit) {
    val ui = LocalUiCopy.current
    val controls = LocalPremiumAccount.current ?: return
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PremiumActionValue?>(null) }
    PremiumAccountPage(ui.s(Res.string.reviewer_access), onBack) {
        Text(ui.s(Res.string.reviewer_description))
        SecretInput(code, { code = it.take(128) }, ui.s(Res.string.reviewer_code), !busy)
        GradientButton(enabled = !busy && code.trim().length in 24..128, onClick = {
            busy = true
            scope.launch {
                try {
                    result = controls.activateReview(code.trim())
                    if (result?.issue == null) code = ""
                } finally {
                    busy = false
                }
            }
        }) { Text(ui.s(Res.string.reviewer_activate)) }
        if (result?.issue == PremiumActionIssue.InvalidCode && !busy) {
            Text(ui.s(Res.string.reviewer_invalid_code), color = MaterialTheme.colorScheme.error)
        } else {
            PremiumActionFeedback(busy, result, ui.s(Res.string.reviewer_activated))
        }
    }
}

@Composable
internal fun PremiumProtectionPrompt(onChoice: (protect: Boolean) -> Boolean) {
    val ui = LocalUiCopy.current
    var failed by remember { mutableStateOf(false) }

    fun choose(protect: Boolean) {
        failed = !onChoice(protect)
    }

    AlertDialog(
        onDismissRequest = { choose(protect = false) },
        title = { Text(ui.s(Res.string.premium_protection_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ui.s(Res.string.premium_protection_description))
                if (failed) {
                    Text(ui.s(Res.string.premium_protection_save_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { choose(protect = true) }) {
                Text(ui.s(Res.string.premium_protect_subscription))
            }
        },
        dismissButton = {
            TextButton(onClick = { choose(protect = false) }) {
                Text(ui.s(Res.string.premium_protection_later))
            }
        },
    )
}

@Composable
internal fun PremiumRecoveryScreen(onBack: () -> Unit) {
    val ui = LocalUiCopy.current
    val controls = LocalPremiumAccount.current ?: return
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PremiumActionValue?>(null) }
    var showInstallation by remember { mutableStateOf(false) }
    var installationResult by remember { mutableStateOf<PremiumActionValue?>(null) }
    var devices by remember { mutableStateOf<List<PremiumDevice>?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var challenge by remember { mutableStateOf<String?>(null) }
    var seconds by remember { mutableStateOf(0L) }
    var pending by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<PremiumConfirmation?>(null) }
    val scope = rememberCoroutineScope()

    fun apply(value: PremiumActionValue, message: String?) {
        result = value
        success = if (value.issue == null) message else null
        value.devices?.let { devices = it }
        value.code?.let { code = it }
        value.challenge?.let {
            challenge = it
            seconds = value.challengeSeconds
        }
    }

    fun act(message: String? = null, operation: suspend () -> PremiumActionValue) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                apply(operation(), message)
                val saved = controls.pending()
                pending = saved.pending
                code = saved.code
            } finally { busy = false }
        }
    }

    LaunchedEffect(controls) {
        if (controls.commercialAvailable) {
            val saved = controls.pending()
            code = saved.code
            pending = saved.pending
        }
    }
    LaunchedEffect(challenge) {
        if (challenge == null) return@LaunchedEffect
        val initial = seconds
        val clock = TimeSource.Monotonic.markNow()
        while (seconds > 0) {
            delay(1000)
            seconds = (initial - clock.elapsedNow().inWholeSeconds).coerceAtLeast(0)
        }
        challenge = null
        result = PremiumActionValue(issue = PremiumActionIssue.Expired)
    }

    PremiumAccountPage(ui.s(Res.string.premium_recovery), onBack) {
        if (!controls.commercialAvailable) {
            Text(ui.s(Res.string.premium_remote_configuration))
            PremiumRecoverySupport(controls.copy)
            return@PremiumAccountPage
        }
        Text(ui.s(Res.string.premium_recovery_description))
        Text(ui.s(Res.string.premium_recovery_privacy), style = MaterialTheme.typography.bodyMedium)
        PremiumPrivacyLink()
        PremiumActionFeedback(busy, result, success)
        EditorialSection(ui.s(Res.string.premium_recover_device)) {
            TextButton(enabled = !busy, onClick = {
                installationResult = null
                showInstallation = true
                busy = true
                scope.launch {
                    try {
                        installationResult = controls.installation()
                    } finally {
                        busy = false
                    }
                }
            }) {
                Text(ui.s(Res.string.premium_show_device_id))
            }
        }
        if (!controls.managementAvailable) {
            Text(ui.s(Res.string.premium_remote_configuration))
            PremiumRecoverySupport(controls.copy)
            return@PremiumAccountPage
        }
        if (pending) {
            Text(ui.s(Res.string.premium_recovery_pending))
            TextButton(enabled = !busy, onClick = { act(ui.s(Res.string.premium_recovery_done), controls.retry) }) {
                Text(ui.s(Res.string.retry))
            }
        }
        code?.let { secret ->
            EditorialSection(ui.s(Res.string.premium_recovery_save_title)) {
                Text(ui.s(Res.string.premium_recovery_save_description))
                Text(secret)
                TextButton(onClick = { controls.copy(secret) }) { Text(ui.s(Res.string.premium_copy)) }
                TextButton(enabled = !busy, onClick = { act(operation = controls.dismissCode) }) {
                    Text(ui.s(Res.string.premium_recovery_saved))
                }
            }
        }
        RecoveryForm(!busy && !pending) { pairing, credential, replace ->
            act(ui.s(Res.string.premium_restore_done)) { controls.restore(pairing, credential, replace) }
        }
        PremiumRecoverySupport(controls.copy)
        EditorialSection(ui.s(Res.string.premium_authorize_device)) {
            var target by remember { mutableStateOf("") }
            OutlinedTextField(target, { target = it.take(43) }, label = { Text(ui.s(Res.string.premium_device_id)) },
                singleLine = true, enabled = !busy && !pending, modifier = Modifier.fillMaxWidth())
            TextButton(enabled = !busy && !pending && target.trim().length == 43, onClick = {
                val id = target.trim()
                confirmation = PremiumConfirmation(
                    ui.s(Res.string.premium_authorize_device), id,
                    { act { controls.approve(id) } },
                )
            }) { Text(ui.s(Res.string.premium_authorize_device)) }
            challenge?.let { proof ->
                Text(ui.s(Res.string.premium_pair_challenge))
                Text(proof)
                Text(ui.s(Res.string.premium_pair_expires, seconds.toInt()))
                TextButton(onClick = { controls.copy(proof) }) { Text(ui.s(Res.string.premium_copy)) }
            }
        }
        EditorialSection(ui.s(Res.string.premium_recovery_code)) {
            TextButton(enabled = !busy && !pending, onClick = {
                confirmation = PremiumConfirmation(ui.s(Res.string.premium_rotate_code), ui.s(Res.string.premium_revoke_code_description)) {
                    act(operation = controls.rotateCode)
                }
            }) { Text(ui.s(Res.string.premium_rotate_code)) }
            TextButton(enabled = !busy && !pending, onClick = {
                confirmation = PremiumConfirmation(ui.s(Res.string.premium_revoke_code),
                    ui.s(Res.string.premium_revoke_code_description)) {
                    act(ui.s(Res.string.premium_recovery_done), controls.revokeCode)
                }
            }) { Text(ui.s(Res.string.premium_revoke_code)) }
        }
        EditorialSection(ui.s(Res.string.premium_devices)) {
            TextButton(enabled = !busy, onClick = { act(operation = controls.devices) }) {
                Text(ui.s(Res.string.premium_list_devices))
            }
            devices?.forEach { device ->
                Text(ui.s(if (device.manager) Res.string.premium_manager else Res.string.premium_access_only))
                Text(device.installationId, style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onClick = { controls.copy(device.installationId) }) { Text(ui.s(Res.string.premium_copy)) }
                    TextButton(enabled = !busy && !pending && devices.orEmpty().any { it.manager && it.installationId != device.installationId }, onClick = {
                        confirmation = PremiumConfirmation(ui.s(Res.string.premium_revoke_device), device.installationId) {
                            act(ui.s(Res.string.premium_recovery_done)) {
                                val revoked = controls.revokeDevice(device.installationId)
                                if (revoked.issue == null) devices = devices.orEmpty().filterNot { it == device }
                                revoked
                            }
                        }
                    }) { Text(ui.s(Res.string.premium_revoke_device)) }
                }
            }
        }
    }
    if (showInstallation) {
        val id = installationResult?.installation
        AlertDialog(
            onDismissRequest = { showInstallation = false },
            title = { Text(ui.s(Res.string.premium_current_device_id)) },
            text = {
                when {
                    id != null -> Text(id)
                    installationResult == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> Text(ui.s(Res.string.premium_device_id_unavailable))
                }
            },
            confirmButton = {
                if (id != null) {
                    TextButton(onClick = { controls.copy(id) }) { Text(ui.s(Res.string.premium_copy)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallation = false }) { Text(ui.s(Res.string.premium_device_id_close)) }
            },
        )
    }
    confirmation?.let { dialog ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(dialog.title) },
            text = { Text(dialog.description) },
            confirmButton = { TextButton(onClick = { confirmation = null; dialog.action() }) {
                Text(ui.s(Res.string.premium_confirm))
            } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(ui.s(Res.string.cancel)) } })
    }
}

private const val PREMIUM_SUPPORT_EMAIL = "support@jecsdev.com"

@Composable
private fun PremiumRecoverySupport(copy: (String) -> Unit) {
    val ui = LocalUiCopy.current
    val uriHandler = LocalUriHandler.current
    var mailFailed by remember { mutableStateOf(false) }
    var addressCopied by remember { mutableStateOf(false) }

    EditorialSection(ui.s(Res.string.premium_support_title)) {
        Text(ui.s(Res.string.premium_support_description))
        Text(PREMIUM_SUPPORT_EMAIL, style = MaterialTheme.typography.bodyMedium)
        Column {
            TextButton(onClick = {
                addressCopied = false
                mailFailed = runCatching { uriHandler.openUri("mailto:$PREMIUM_SUPPORT_EMAIL") }.isFailure
            }) {
                Text(ui.s(Res.string.premium_support_open_email))
            }
            TextButton(onClick = {
                copy(PREMIUM_SUPPORT_EMAIL)
                addressCopied = true
                mailFailed = false
            }) {
                Text(ui.s(Res.string.premium_support_copy_email))
            }
        }
        if (mailFailed || addressCopied) {
            Text(
                ui.s(if (mailFailed) Res.string.premium_support_email_unavailable else Res.string.premium_support_email_copied),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (mailFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private data class PremiumConfirmation(val title: String, val description: String, val action: () -> Unit)

@Composable
private fun RecoveryForm(enabled: Boolean, onRestore: (Boolean, String, String?) -> Unit) {
    val ui = LocalUiCopy.current
    var pairing by remember { mutableStateOf(false) }
    var credential by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !pairing, enabled = enabled, onClick = { pairing = false; credential = "" },
            label = { Text(ui.s(Res.string.premium_recovery_code)) })
        FilterChip(selected = pairing, enabled = enabled, onClick = { pairing = true; credential = "" },
            label = { Text(ui.s(Res.string.premium_pairing_code)) })
    }
    SecretInput(credential, { credential = it.take(43) }, ui.s(
        if (pairing) Res.string.premium_pairing_code else Res.string.premium_recovery_code), enabled)
    OutlinedTextField(replace, { replace = it.take(43) }, label = { Text(ui.s(Res.string.premium_replace_device)) },
        enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
        supportingText = { Text(ui.s(Res.string.premium_replace_description)) })
    GradientButton(enabled = enabled && credential.trim().length == 43 && replace.trim().length in listOf(0, 43),
        onClick = {
            onRestore(pairing, credential.trim(), replace.trim().takeUnless(String::isEmpty))
            credential = ""
        }) { Text(ui.s(Res.string.billing_restore)) }
}

@Composable
private fun SecretInput(value: String, change: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, change, label = { Text(label) }, enabled = enabled, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PremiumAccountPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScreenBackButton(onBack)
        EditorialHeader(title, compact = true)
        content()
    }
}

@Composable
private fun PremiumActionFeedback(busy: Boolean, result: PremiumActionValue?, success: String?) {
    val ui = LocalUiCopy.current
    val message = when (result?.issue) {
        PremiumActionIssue.Unavailable -> Res.string.billing_verification_unavailable
        PremiumActionIssue.Configuration -> Res.string.premium_remote_configuration
        PremiumActionIssue.Integrity -> Res.string.billing_integrity_error
        PremiumActionIssue.Unauthorized -> Res.string.billing_restore_required
        PremiumActionIssue.InvalidCode -> Res.string.premium_invalid_code
        PremiumActionIssue.Conflict -> Res.string.premium_recovery_conflict
        PremiumActionIssue.Expired -> Res.string.premium_recovery_expired
        PremiumActionIssue.Rejected -> Res.string.billing_rejected
        null -> null
    }
    when {
        busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
        message != null -> Text(ui.s(message), color = MaterialTheme.colorScheme.error)
        result != null && success != null -> Text(success, color = MaterialTheme.colorScheme.primary)
    }
}
