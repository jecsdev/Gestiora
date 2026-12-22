package com.jecsdev.gestiora.presentation.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import com.jecsdev.gestiora.domain.repository.BillingAvailability
import com.jecsdev.gestiora.domain.repository.BillingState
import com.jecsdev.gestiora.domain.repository.PurchaseState
import com.jecsdev.gestiora.domain.repository.SubscriptionPlan
import com.jecsdev.gestiora.domain.repository.prepaidSavings
import com.jecsdev.gestiora.domain.repository.blocksCheckout
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import gestiora.shared.presentation.ui.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource

private enum class PremiumBenefit(
    val title: StringResource,
    val detail: StringResource,
    val icon: DrawableResource,
) {
    History(Res.string.premium_history, Res.string.premium_history_detail, Res.drawable.premium_history),
    Reports(Res.string.premium_reports, Res.string.premium_reports_detail, Res.drawable.premium_report),
    Statistics(Res.string.premium_statistics, Res.string.premium_statistics_detail, Res.drawable.premium_chart),
    Journal(Res.string.premium_journal, Res.string.premium_journal_detail, Res.drawable.premium_journal),
}

@Composable
internal fun PremiumScreen(
    onBack: () -> Unit,
    onPlans: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
    onHistory: (() -> Unit)? = null,
    onStatistics: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    onJournal: (() -> Unit)? = null,
) {
    val ui = LocalUiCopy.current
    var expanded by retain { mutableStateOf<PremiumBenefit?>(PremiumBenefit.History) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(scrollState).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ScreenBackButton(onBack)
        PastelHero {
            val status = when (LocalPremiumBilling.current?.source) {
                com.jecsdev.gestiora.domain.repository.EntitlementSource.AuthorizedReview -> Res.string.reviewer_activated
                com.jecsdev.gestiora.domain.repository.EntitlementSource.VerifiedPurchase -> Res.string.billing_active
                else -> Res.string.premium_planned
            }
            EditorialStatus(ui.s(status))
            EditorialHeader(
                title = ui.s(Res.string.settings_premium_title),
                supporting = ui.s(Res.string.premium_intro),
            )
        }
        onHistory?.let { OpenPrenatalHistoryCard(it) }
        EditorialSection(ui.s(Res.string.premium_benefits_title)) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    PremiumBenefit.entries.forEach { benefit ->
                        if (benefit != PremiumBenefit.History) HorizontalDivider()
                        val action = when (benefit) {
                            PremiumBenefit.Reports -> onReport
                            PremiumBenefit.Statistics -> onStatistics
                            PremiumBenefit.Journal -> onJournal
                            else -> null
                        }
                        PremiumBenefitRow(benefit, expanded == benefit, action) {
                            expanded = if (expanded == benefit) null else benefit
                        }
                    }
                }
            }
        }
        GradientButton(onClick = onPlans, modifier = Modifier.fillMaxWidth()) {
            Text(ui.s(Res.string.premium_view_plans))
        }
        Text(
            ui.s(Res.string.premium_free_features),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PremiumBenefitRow(benefit: PremiumBenefit, expanded: Boolean, action: (() -> Unit)?, onClick: () -> Unit) {
    val ui = LocalUiCopy.current
    val color = MaterialTheme.colorScheme.primary
    val duration = if (LocalReducedMotion.current) 0 else 220
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(duration),
        label = "Premium benefit chevron",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = ui.s(if (expanded) Res.string.premium_collapse else Res.string.premium_expand),
                onClick = onClick,
            ).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PremiumIcon(benefit.icon)
        Text(ui.s(benefit.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Canvas(Modifier.size(20.dp).graphicsLayer { rotationZ = chevronRotation }) {
            val left = Offset(size.width * 0.22f, size.height * 0.36f)
            val middle = Offset(size.width * 0.5f, size.height * 0.64f)
            val right = Offset(size.width * 0.78f, left.y)
            drawLine(color, left, middle, cap = StrokeCap.Round, strokeWidth = 2.dp.toPx())
            drawLine(color, middle, right, cap = StrokeCap.Round, strokeWidth = 2.dp.toPx())
        }
    }
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(tween(duration)) + expandVertically(tween(duration), expandFrom = Alignment.Top),
        exit = fadeOut(tween(duration)) + shrinkVertically(tween(duration), shrinkTowards = Alignment.Top),
    ) {
        Column(
            (if (expanded) Modifier else Modifier.clearAndSetSemantics {})
                .padding(start = 56.dp, end = 8.dp, bottom = 14.dp),
        ) {
            Text(ui.s(benefit.detail), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.let { TextButton(onClick = it) { Text(ui.s(Res.string.premium_open_feature)) } }
        }
    }
}

@Composable
private fun PremiumIcon(icon: DrawableResource) {
    Surface(
        modifier = Modifier.size(36.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun PremiumRecordsBanner(onPlans: () -> Unit, onHistory: (() -> Unit)? = null) {
    if (onHistory != null) {
        OpenPrenatalHistoryCard(onHistory)
        return
    }
    val ui = LocalUiCopy.current
    PastelHero {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PremiumIcon(Res.drawable.premium_sparkles)
            Text(ui.s(Res.string.premium_records_label), style = MaterialTheme.typography.labelLarge)
        }
        EditorialHeader(
            title = ui.s(Res.string.premium_history),
            supporting = ui.s(Res.string.premium_records_summary),
            compact = true,
        )
        GradientButton(onClick = onPlans, modifier = Modifier.fillMaxWidth()) {
            Text(ui.s(Res.string.premium_records_view_plans))
        }
    }
}

@Composable
private fun OpenPrenatalHistoryCard(onHistory: () -> Unit) {
    val ui = LocalUiCopy.current
    PastelHero {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PremiumIcon(Res.drawable.premium_history)
            Text(ui.s(Res.string.premium_history_preview), style = MaterialTheme.typography.labelLarge)
        }
        EditorialHeader(
            title = ui.s(Res.string.premium_history),
            supporting = ui.s(Res.string.premium_history_timeline_summary),
            compact = true,
        )
        GradientButton(onClick = onHistory, modifier = Modifier.fillMaxWidth()) {
            Text(ui.s(Res.string.premium_history_open))
        }
    }
}

@Composable
internal fun PremiumPlansScreen(onBack: () -> Unit, onRecover: (() -> Unit)? = null) {
    val ui = LocalUiCopy.current
    val controls = LocalPremiumBilling.current
    val state = controls?.state ?: BillingState()
    var selection by retain { mutableStateOf<SubscriptionPlan?>(null) }
    val selected = selection?.takeIf { it in state.plans } ?: state.plans.firstOrNull()
    val monthly = state.plans.firstOrNull { it.autoRenews && it.offerId == null }
    val busy = state.purchase in setOf(PurchaseState.Buying, PurchaseState.Restoring, PurchaseState.Verifying)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ScreenBackButton(onBack)
        EditorialHeader(ui.s(Res.string.premium_plans))
        when (state.availability) {
            BillingAvailability.Loading -> CircularProgressIndicator()
            BillingAvailability.Error -> Text(ui.s(Res.string.billing_error))
            BillingAvailability.Unavailable -> Text(ui.s(Res.string.billing_unavailable))
            BillingAvailability.Available -> {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((autoRenews, plans) in state.plans.groupBy { it.autoRenews }) {
                        EditorialSection(ui.s(if (autoRenews) Res.string.premium_monthly else Res.string.premium_upfront)) {
                            EditorialRecordCard {
                                for (plan in plans) {
                                    val isSelected = plan == selected
                                    Row(
                                        Modifier.fillMaxWidth().selectable(isSelected, enabled = !busy, role = Role.RadioButton) {
                                            selection = plan
                                        }.padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        RadioButton(selected = isSelected, onClick = null, enabled = !busy)
                                        Column {
                                            for (phase in plan.introductoryPhases) {
                                                val period = billingPeriodLabel(ui, phase.period)
                                                Text(ui.s(Res.string.billing_intro_phase, phase.formattedPrice, period, phase.cycles))
                                            }
                                            Text(LocalUiCopy.current.s(Res.string.premium_price_currency, plan.formattedPrice, plan.currency), style = MaterialTheme.typography.titleMedium)
                                            plan.months?.let { Text(premiumMonths(ui, it)) }
                                            Text(ui.s(if (autoRenews) Res.string.billing_auto_renew else Res.string.billing_no_renew))
                                            if (!autoRenews && plan.offerId == null) prepaidSavings(monthly, plan)?.let { micros ->
                                                Text(ui.s(Res.string.premium_upfront_savings, formatBillingAmount(ui, micros, plan.currency)))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val message = when (state.purchase) {
            PurchaseState.Idle -> if (state.availability == BillingAvailability.Available && !state.canPurchase)
                Res.string.premium_purchases_unavailable else null
            PurchaseState.Verifying -> Res.string.billing_verifying
            PurchaseState.RestoreRequired -> Res.string.billing_restore_required
            PurchaseState.Expired -> Res.string.billing_expired
            PurchaseState.IntegrityError -> Res.string.billing_integrity_error
            PurchaseState.Buying -> Res.string.billing_buying
            PurchaseState.Restoring -> Res.string.billing_restoring
            PurchaseState.Pending -> Res.string.billing_pending
            PurchaseState.Cancelled -> Res.string.billing_cancelled
            PurchaseState.VerificationUnavailable -> Res.string.billing_verification_unavailable
            PurchaseState.Rejected -> Res.string.billing_rejected
            PurchaseState.Active -> if (controls?.source == com.jecsdev.gestiora.domain.repository.EntitlementSource.AuthorizedReview)
                Res.string.reviewer_activated else Res.string.billing_active
            PurchaseState.NothingToRestore -> Res.string.billing_nothing_to_restore
            PurchaseState.Error -> Res.string.billing_error
        }
        message?.let { Text(ui.s(it)) }
        if (controls != null) {
            Text(
                ui.s(Res.string.premium_checkout_privacy),
                style = MaterialTheme.typography.bodyMedium,
            )
            PremiumPrivacyLink()
            TextButton(onClick = controls.restore, enabled = !busy) { Text(ui.s(Res.string.billing_restore)) }
            onRecover?.let { TextButton(onClick = it, enabled = !busy) { Text(ui.s(Res.string.premium_recovery)) } }
            if (selected != null) {
                GradientButton(
                    onClick = { controls.buy(selected) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.canPurchase && !state.purchase.blocksCheckout,
                ) { Text(ui.s(Res.string.billing_continue)) }
            }
            if (state.availability == BillingAvailability.Error) {
                TextButton(onClick = controls.retry, enabled = !busy) { Text(ui.s(Res.string.retry)) }
            }
            TextButton(onClick = controls.manage) { Text(ui.s(Res.string.billing_manage)) }
        }
    }
}

private fun billingPeriodLabel(ui: UiCopy, period: String): String {
    val (_, amount, unit) = Regex("(P)([0-9]+)([DWMY])").matchEntire(period)?.destructured ?: return period
    val count = amount.toIntOrNull() ?: return period
    return when (unit) {
        "M" -> premiumMonths(ui, count)
        "D" -> ui.s(if (count == 1) Res.string.billing_day else Res.string.billing_days, count)
        "W" -> ui.s(if (count == 1) Res.string.billing_week else Res.string.billing_weeks, count)
        else -> ui.s(if (count == 1) Res.string.billing_year else Res.string.billing_years, count)
    }
}

private fun formatBillingAmount(ui: UiCopy, micros: Long, currency: String): String {
    val decimal = (micros % 1_000_000).toString().padStart(6, '0').trimEnd('0')
    return ui.s(Res.string.billing_savings_amount, micros / 1_000_000, decimal.ifEmpty { "0" }, currency)
}

private fun premiumMonths(ui: UiCopy, months: Int): String =
    if (months == 1) ui.s(Res.string.premium_one_month)
    else ui.s(Res.string.premium_month_count, months)

@Preview(name = "Premium · benefits · dark", widthDp = 384, heightDp = 820, locale = "es")
@Composable
private fun PremiumPreview() {
    PreviewContent(dark = true) { PremiumScreen(onBack = {}, onPlans = {}) }
}

@Preview(name = "Premium · plans · light", widthDp = 360, heightDp = 760, locale = "en")
@Composable
private fun PremiumPlansPreview() {
    PreviewContent(dark = false) { PremiumPlansScreen(onBack = {}) }
}

@Preview(name = "Premium · records banner · light", widthDp = 320, locale = "es")
@Preview(name = "Premium · records banner · dark", widthDp = 320, locale = "es", uiMode = 0x20)
@Composable
private fun PremiumRecordsBannerPreview() {
    PreviewContent(dark = isSystemInDarkTheme()) {
        Column(Modifier.padding(24.dp)) { PremiumRecordsBanner(onPlans = {}) }
    }
}
