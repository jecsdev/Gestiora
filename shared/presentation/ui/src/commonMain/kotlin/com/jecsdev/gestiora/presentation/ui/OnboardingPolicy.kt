package com.jecsdev.gestiora.presentation.ui

import com.jecsdev.gestiora.domain.models.DatingMethod
import com.jecsdev.gestiora.domain.models.PregnancyDating

internal enum class OnboardingBackAction { BLOCK, DISMISS_DISCARD, PREVIOUS_STEP, CONFIRM_DISCARD, SYSTEM }

internal fun onboardingBackAction(step: Int, editingProfile: Boolean, saving: Boolean, discardOpen: Boolean): OnboardingBackAction = when {
    saving -> OnboardingBackAction.BLOCK
    discardOpen -> OnboardingBackAction.DISMISS_DISCARD
    step > 1 -> OnboardingBackAction.PREVIOUS_STEP
    editingProfile -> OnboardingBackAction.CONFIRM_DISCARD
    step == 1 -> OnboardingBackAction.PREVIOUS_STEP
    else -> OnboardingBackAction.SYSTEM
}

internal fun pregnancyDateRange(today: String, allowFuture: Boolean = false): ClosedRange<String> =
    pregnancyMonthOffset(today, -9)..(if (allowFuture) pregnancyMonthOffset(today, 9) else today)

private fun pregnancyMonthOffset(date: String, months: Int): String {
    val month = requireNotNull(shiftCalendarMonth(date.take(7), months))
    val lastDay = calendarMonthDays(month).filterNotNull().last { it.startsWith(month) }
    return minOf(month + date.drop(7), lastDay)
}

internal fun pregnancyDatesWithinRange(draft: PregnancyDating, original: PregnancyDating?, today: String): Boolean {
    val previous = original?.takeIf { it.method == draft.method }
    fun allowed(date: String?, saved: String?, allowFuture: Boolean = false): Boolean =
        date == null || date == saved ||
            (isoToUtcMillis(date) != null && date in pregnancyDateRange(today, allowFuture))

    return when (draft.method) {
        DatingMethod.FUM -> allowed(draft.lmp, previous?.lmp) &&
            allowed(draft.dueDate, previous?.dueDate, allowFuture = true)
        else -> allowed(draft.referenceDate, previous?.referenceDate)
    }
}

/** Personal edits must not force a change to historical pregnancy dates. */
internal fun profileDatingToSave(draft: PregnancyDating, original: PregnancyDating?, ongoing: Boolean): PregnancyDating? {
    val unchanged = original != null && draft.method == original.method && when (draft.method) {
        DatingMethod.FUM -> draft.lmp == original.lmp?.takeUnless(String::isBlank) &&
            draft.dueDate == original.dueDate?.takeUnless(String::isBlank)
        else -> draft.referenceDate == original.referenceDate && draft.referenceWeeks == original.referenceWeeks &&
            draft.referenceDays == (original.referenceDays ?: 0)
    }
    return when {
        unchanged -> original
        ongoing -> draft
        else -> null
    }
}
