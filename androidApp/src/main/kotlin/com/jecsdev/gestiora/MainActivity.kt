package com.jecsdev.gestiora

import android.os.Bundle
import android.net.Uri
import androidx.compose.runtime.collectAsState
import com.jecsdev.gestiora.billing.PlayPremiumBilling
import com.jecsdev.gestiora.domain.repository.BillingRepository
import com.jecsdev.gestiora.domain.repository.PremiumRepository
import com.jecsdev.gestiora.domain.repository.EntitlementSource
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

        setContent {
            val app = application as GestioraApplication
            val billing = remember(app) { app.graph.koin.get<PlayPremiumBilling>() }
            val premium = remember(app) { app.graph.koin.get<PremiumRepository>() }
            val entitlement by premium.entitlement.collectAsState()
            val billingState by billing.billingState.collectAsState()
            val hasAccess = premium::hasAccess
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                resumed++
                app.refreshReminders()
            }
            val enabled = remember(resumed) { AndroidReminderScheduler.notificationsEnabled(this) }
            val journal = remember(app) {
                val repository = app.graph.koin.get<ProtectedPregnancyJournal>()
                PregnancyJournalControls(
                    load = { check(hasAccess()); withContext(Dispatchers.IO) { check(hasAccess()); repository.list() } },
                    save = { entry -> withContext(Dispatchers.IO) { check(hasAccess()); repository.save(entry) } },
                    delete = { id -> withContext(Dispatchers.IO) { check(hasAccess()); repository.delete(id) } },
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
            ), nativeAd = rememberNativeAdContent(this), prenatalHistoryPreview = premiumFeaturePreview,
                premiumActive = entitlement?.source == EntitlementSource.VerifiedPurchase && hasAccess(),
                billingControls = PremiumBillingControls(
                    state = billingState,
                    buy = { billing.purchase(this, it) },
                    restore = { billing.refresh(restore = true) },
                    retry = { billing.refresh() },
                    manage = { managePremiumSubscription() },
                    hasAccess = hasAccess,
                ),
                clinicalAttachment = rememberClinicalAttachments(app, allowImport = entitlement != null && hasAccess(), hasAccess = hasAccess),
                prenatalReport = rememberPrenatalReport(app, hasAccess),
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
