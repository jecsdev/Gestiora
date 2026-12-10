package com.jecsdev.gestiora.presentation.ui

import gestiora.shared.presentation.ui.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jecsdev.gestiora.domain.models.PregnancyProfile
import com.jecsdev.gestiora.presentation.viewmodels.ProfileViewModel
import com.jecsdev.gestiora.presentation.viewmodels.EducationViewModel
import org.koin.compose.koinInject

internal data class BabyMilestone(val label: StringResource, val illustration: DrawableResource)

internal data class BabyStage(
    val from: Int,
    val size: StringResource,
    val sizeIllustration: DrawableResource,
    val text: StringResource,
    val milestones: List<BabyMilestone>,
)

private val stages = listOf(
    BabyStage(
        from = 0,
        size = Res.string.a_poppy_seed,
        sizeIllustration = Res.drawable.baby_size_poppy_seed,
        text = Res.string.early_structures_form_and_neural_tube_development_begins,
        milestones = listOf(
            BabyMilestone(Res.string.implantation, Res.drawable.baby_milestone_implantation),
            BabyMilestone(Res.string.neural_tube_formation_begins, Res.drawable.baby_milestone_neural_tube),
            BabyMilestone(Res.string.the_primitive_heart_forms, Res.drawable.baby_milestone_primitive_heart),
        ),
    ),
    BabyStage(
        from = 8,
        size = Res.string.a_raspberry,
        sizeIllustration = Res.drawable.baby_size_raspberry,
        text = Res.string.fingers_facial_features_and_major_organs_develop,
        milestones = listOf(
            BabyMilestone(Res.string.developing_fingers, Res.drawable.baby_milestone_developing_fingers),
            BabyMilestone(Res.string.spontaneous_movements, Res.drawable.baby_milestone_spontaneous_movements),
            BabyMilestone(Res.string.developing_organs, Res.drawable.baby_milestone_developing_organs),
        ),
    ),
    BabyStage(
        from = 12,
        size = Res.string.a_lime,
        sizeIllustration = Res.drawable.baby_size_lime,
        text = Res.string.the_main_structures_continue_to_develop,
        milestones = listOf(
            BabyMilestone(Res.string.early_reflexes, Res.drawable.baby_milestone_early_reflexes),
            BabyMilestone(Res.string.developing_nails, Res.drawable.baby_milestone_developing_nails),
            BabyMilestone(Res.string.end_of_the_first_trimester, Res.drawable.baby_milestone_first_trimester_end),
        ),
    ),
    BabyStage(
        from = 16,
        size = Res.string.an_avocado,
        sizeIllustration = Res.drawable.baby_size_avocado,
        text = Res.string.muscles_strengthen_and_the_baby_may_respond_to,
        milestones = listOf(
            BabyMilestone(Res.string.coordinated_movements, Res.drawable.baby_milestone_coordinated_movements),
            BabyMilestone(Res.string.hardening_skeleton, Res.drawable.baby_milestone_hardening_skeleton),
            BabyMilestone(Res.string.developing_hearing, Res.drawable.baby_milestone_developing_hearing),
        ),
    ),
    BabyStage(
        from = 20,
        size = Res.string.a_banana,
        sizeIllustration = Res.drawable.baby_size_banana,
        text = Res.string.many_people_begin_to_notice_movements_more_clearly,
        milestones = listOf(
            BabyMilestone(Res.string.sleep_cycles, Res.drawable.baby_milestone_sleep_cycles),
            BabyMilestone(Res.string.protective_vernix, Res.drawable.baby_milestone_protective_vernix),
            BabyMilestone(Res.string.noticeable_movements, Res.drawable.baby_milestone_noticeable_movements),
        ),
    ),
    BabyStage(
        from = 24,
        size = Res.string.an_ear_of_corn,
        sizeIllustration = Res.drawable.baby_size_corn,
        text = Res.string.the_lungs_and_brain_continue_to_mature_rapidly,
        milestones = listOf(
            BabyMilestone(Res.string.responds_to_sounds, Res.drawable.baby_milestone_responds_to_sounds),
            BabyMilestone(Res.string.developing_lungs, Res.drawable.baby_milestone_developing_lungs),
            BabyMilestone(Res.string.gaining_body_fat, Res.drawable.baby_milestone_gaining_body_fat),
        ),
    ),
    BabyStage(
        from = 28,
        size = Res.string.an_eggplant,
        sizeIllustration = Res.drawable.baby_size_eggplant,
        text = Res.string.the_baby_can_open_and_close_their_eyes,
        milestones = listOf(
            BabyMilestone(Res.string.opens_eyes, Res.drawable.baby_milestone_opens_eyes),
            BabyMilestone(Res.string.brain_growth, Res.drawable.baby_milestone_brain_growth),
            BabyMilestone(Res.string.start_of_the_third_trimester, Res.drawable.baby_milestone_third_trimester_start),
        ),
    ),
    BabyStage(
        from = 32,
        size = Res.string.a_small_pumpkin,
        sizeIllustration = Res.drawable.baby_size_pumpkin,
        text = Res.string.the_baby_accumulates_fat_and_practises_breathing_movements,
        milestones = listOf(
            BabyMilestone(Res.string.complete_nails, Res.drawable.baby_milestone_complete_nails),
            BabyMilestone(Res.string.firmer_bones, Res.drawable.baby_milestone_firmer_bones),
            BabyMilestone(Res.string.changing_position, Res.drawable.baby_milestone_changing_position),
        ),
    ),
    BabyStage(
        from = 36,
        size = Res.string.a_romaine_lettuce,
        sizeIllustration = Res.drawable.baby_size_romaine,
        text = Res.string.the_baby_continues_to_gain_weight_and_prepare,
        milestones = listOf(
            BabyMilestone(Res.string.lung_maturation, Res.drawable.baby_milestone_lung_maturation),
            BabyMilestone(Res.string.movements_continue_until_birth, Res.drawable.baby_milestone_ongoing_movements),
            BabyMilestone(Res.string.final_preparations, Res.drawable.baby_milestone_final_preparations),
        ),
    ),
)

internal fun babyStage(week: Int): BabyStage = stages.last { week.coerceIn(4, 40) >= it.from }
internal fun babyReferenceWeek(week: Int): Int = listOf(36, 28, 20, 16, 12, 8, 4).first { week.coerceIn(4, 40) >= it }

@Composable
internal fun BabyScreen(
    profile: PregnancyProfile,
    viewModel: ProfileViewModel,
    catalogTransition: Transition<Boolean>,
    showBabyContent: Boolean,
    onCatalogOpenChange: (Boolean) -> Unit,
) {
    val actualWeek = viewModel.preview(profile.dating, todayIsoDate())?.weeks
    var chosen by retain(profile.dating) { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val reducedMotion = LocalReducedMotion.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val catalogOffset = with(LocalDensity.current) { 28.dp.roundToPx() } * direction
    catalogTransition.AnimatedVisibility(
        visible = { it },
        enter = if (reducedMotion) EnterTransition.None else
            fadeIn(tween(220)) + slideInHorizontally(tween(220)) { catalogOffset },
        exit = if (reducedMotion) ExitTransition.None else
            fadeOut(tween(220)) + slideOutHorizontally(tween(220)) { catalogOffset },
    ) {
        EducationalCatalogScreen(koinInject<EducationViewModel>()) { onCatalogOpenChange(false) }
    }
    if (!showBabyContent) return
    BabyScreenContent(profile.babyName, actualWeek, chosen, scroll, { chosen = it }) { onCatalogOpenChange(true) }
}

@Composable
private fun BabyScreenContent(
    babyName: String?,
    actualWeek: Int?,
    chosenWeek: Int?,
    scroll: ScrollState,
    onWeekChange: (Int?) -> Unit,
    onCatalogOpen: () -> Unit,
) {
    val ui = LocalUiCopy.current
    val nearestWeek = actualWeek?.coerceIn(4, 40)
    val week = chosenWeek ?: nearestWeek ?: 4
    val stage = babyStage(week)
    val referenceWeek = babyReferenceWeek(week)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding()
            .verticalScroll(scroll).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        EditorialHeader(babyName?.takeIf { it.isNotBlank() } ?: ui.s(Res.string.my_baby), eyebrow = ui.s(Res.string.each_week_a_little_miracle))
        if (actualWeek == null) Text(ui.s(Res.string.check_your_profile_dates_to_find_out_your), style = MaterialTheme.typography.bodySmall)
        if (actualWeek != null && actualWeek !in 4..40) Text(ui.s(Res.string.your_current_week_is_the_explorer_covers_weeks, actualWeek), style = MaterialTheme.typography.bodySmall)
        PastelHero {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    WeekNavigationButton(
                        onClick = { onWeekChange(week - 1) },
                        enabled = week > 4,
                        description = ui.s(Res.string.previous_week),
                        pointsRight = false,
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(ui.s(Res.string.explore_development), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        Text(ui.s(Res.string.week, week), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    }
                    WeekNavigationButton(
                        onClick = { onWeekChange(week + 1) },
                        enabled = week < 40,
                        description = ui.s(Res.string.next_week),
                        pointsRight = true,
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(240.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.32f), CircleShape))
                    BabyIllustration(week, Modifier.fillMaxWidth().heightIn(max = 280.dp))
                }
                Text(ui.s(Res.string.illustrative_reference_stage_week_does_not_represent_exact, referenceWeek), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                PastelStepSlider(
                    value = week,
                    range = 4..40,
                    label = ui.s(Res.string.pregnancy_week),
                    valueLabel = ui.s(Res.string.week, week),
                    onValueChange = { onWeekChange(it) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(ui.s(Res.string.week_4), style = MaterialTheme.typography.labelSmall)
                    Text(ui.s(Res.string.week_40), style = MaterialTheme.typography.labelSmall)
                }
                if (nearestWeek != null && week != nearestWeek) TextButton(onClick = { onWeekChange(null) }) {
                    Text(if (actualWeek == nearestWeek) ui.s(Res.string.back_to_my_week, actualWeek) else ui.s(Res.string.back_to_week, nearestWeek))
                }
            }
        }
        EditorialRecordCard {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ui.s(Res.string.approximate_development), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Image(
                    painter = painterResource(stage.sizeIllustration),
                    contentDescription = null,
                    modifier = Modifier.size(104.dp),
                )
                Text(ui.s(Res.string.about_the_size_of, ui.s(stage.size)), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            }
        }
        EditorialSection(ui.s(Res.string.small_big_milestones)) {
            Text(ui.s(stage.text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            stage.milestones.forEach { milestone ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(milestone.illustration),
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                    )
                    Text(ui.s(milestone.label), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            }
        }
        OutlinedButton(onClick = onCatalogOpen, modifier = Modifier.fillMaxWidth()) {
            Text(ui.s(Res.string.catalog_open))
        }
        BabyQuestionsSection(week)
        Text(ui.s(Res.string.every_pregnancy_is_different_this_information_is_educational), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Preview(name = "My baby · exploring week 17", widthDp = 384, heightDp = 850, locale = "en")
@Composable
private fun BabyScreenPreview() {
    PreviewContent(dark = true) {
        BabyScreenContent(
            babyName = previewProfile.babyName,
            actualWeek = 16,
            chosenWeek = 17,
            scroll = rememberScrollState(),
            onWeekChange = {},
            onCatalogOpen = {},
        )
    }
}

@Composable
private fun WeekNavigationButton(
    onClick: () -> Unit,
    enabled: Boolean,
    description: String,
    pointsRight: Boolean,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(width = 56.dp, height = 48.dp)
            .semantics { contentDescription = description },
        contentPadding = PaddingValues(0.dp),
    ) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val direction = if (pointsRight) 1 else -1
            val tip = center + Offset(3.dp.toPx() * direction, 0f)
            val tailX = center.x - 3.dp.toPx() * direction
            val halfHeight = 6.dp.toPx()
            val chevron = Path().apply {
                moveTo(tailX, center.y - halfHeight)
                lineTo(tip.x, tip.y)
                lineTo(tailX, center.y + halfHeight)
            }
            drawPath(chevron, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
