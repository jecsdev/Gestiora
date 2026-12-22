package com.jecsdev.gestiora

import android.os.Bundle
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jecsdev.gestiora.billing.premiumAccountControls
import com.jecsdev.gestiora.domain.repository.PremiumScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.net.Uri
import androidx.compose.runtime.collectAsState
import com.jecsdev.gestiora.billing.PlayPremiumBilling
import com.jecsdev.gestiora.domain.repository.BillingRepository
import com.jecsdev.gestiora.domain.repository.PremiumRepository
import com.jecsdev.gestiora.domain.repository.PREMIUM_PRODUCT_ID
import com.jecsdev.gestiora.presentation.ui.PremiumBillingControls
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.jecsdev.gestiora.backup.rememberBackupControls
import com.jecsdev.gestiora.attachments.rememberClinicalAttachments
import com.jecsdev.gestiora.presentation.ui.App
import com.jecsdev.gestiora.presentation.ui.NotificationControls
import com.jecsdev.gestiora.reminders.AndroidReminderScheduler
import com.jecsdev.gestiora.report.rememberPrenatalReport
import com.jecsdev.gestiora.data.repository.ProtectedPregnancyJournal
import com.jecsdev.gestiora.presentation.ui.PregnancyJournalControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var resumed by mutableIntStateOf(0)
    private val billing by lazy { (application as GestioraApplication).graph.koin.get<PlayPremiumBilling>() }
    private var networkRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { billing.reconnected() }
    }

    override fun onStart() {
        super.onStart()
        if (billing.remote.config.available) {
            val manager = getSystemService(ConnectivityManager::class.java)
            networkRegistered = runCatching { manager.registerDefaultNetworkCallback(networkCallback) }.isSuccess
        }
    }

    override fun onStop() {
        if (networkRegistered) {
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
            networkRegistered = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumed++
        AndroidReminderScheduler.createChannel(this)
        (application as GestioraApplication).let { app ->
            app.refreshReminders()
            app.graph.koin.get<BillingRepository>().refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (billing.remote.config.available) {
                    while (true) {
                        billing.refreshEntitlement()
                        delay(30_000)
                    }
                }
            }
        }

        setContent {
            val app = application as GestioraApplication
            val premium = remember(app) { app.graph.koin.get<PremiumRepository>() }
            val entitlement by premium.entitlement.collectAsState()
            val billingState by billing.billingState.collectAsState()
            val hasJournal = { premium.hasAccess(PremiumScope.Journal) }
            val hasAttachments = { premium.hasAccess(PremiumScope.ClinicalAttachments) }
            val hasPdf = { premium.hasAccess(PremiumScope.PdfExport) }
            val account = remember(app) { premiumAccountControls(app, billing) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                resumed++
                app.refreshReminders()
            }
            val enabled = remember(resumed) { AndroidReminderScheduler.notificationsEnabled(this) }
            val journal = remember(app) {
                val repository = app.graph.koin.get<ProtectedPregnancyJournal>()
                PregnancyJournalControls(
                    load = { check(hasJournal()); withContext(Dispatchers.IO) { check(hasJournal()); repository.list() } },
                    save = { entry -> withContext(Dispatchers.IO) { check(hasJournal()); repository.save(entry) } },
                    delete = { id -> withContext(Dispatchers.IO) { check(hasJournal()); repository.delete(id) } },
                )
            }
            App(applicationGraph = app.graph, backupControls = rememberBackupControls(app), notificationControls = NotificationControls(
                supported = true,
                enabled = enabled,
                needsRetry = app.reminderRefreshFailed,
                request = {
                    app.refreshReminders()
                    if (!app.reminderRefreshFailed) {
                        val preferences = getSharedPreferences("notification_access", MODE_PRIVATE)
                        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !preferences.getBoolean("requested", false)) {
                            preferences.edit().putBoolean("requested", true).apply()
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            val settings = if (Build.VERSION.SDK_INT >= 26 && AndroidReminderScheduler.appNotificationsEnabled(this)) {
                                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_CHANNEL_ID, AndroidReminderScheduler.channelId(this))
                            } else {
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            }
                            startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                        }
                    }
                },
            ), prenatalHistoryPreview = premiumFeaturePreview,
                premiumActive = entitlement != null && premium.hasAccess(),
                appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                premiumAccount = account,
                billingControls = PremiumBillingControls(
                    state = billingState,
                    buy = { billing.purchase(this, it) },
                    restore = { billing.refresh(restore = true) },
                    retry = { billing.refresh() },
                    manage = { managePremiumSubscription() },
                    hasScope = premium::hasAccess,
                    source = entitlement?.source?.takeIf { premium.hasAccess() },
                ),
                clinicalAttachment = rememberClinicalAttachments(app, allowImport = hasAttachments(), hasAccess = hasAttachments),
                prenatalReport = rememberPrenatalReport(app, hasPdf),
                pregnancyJournal = journal,
            )
        }
    }

    private fun managePremiumSubscription() {
        val uri = Uri.parse("https://play.google.com/store/account/subscriptions").buildUpon()
            .appendQueryParameter("sku", PREMIUM_PRODUCT_ID)
            .appendQueryParameter("package", packageName)
            .build()
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        catch (_: android.content.ActivityNotFoundException) { /* No handler on this device. */ }
    }
}
