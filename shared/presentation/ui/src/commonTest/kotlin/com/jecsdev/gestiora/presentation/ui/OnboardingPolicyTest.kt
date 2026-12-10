package com.jecsdev.gestiora.presentation.ui

import com.jecsdev.gestiora.domain.models.DatingMethod
import com.jecsdev.gestiora.domain.models.PregnancyDating
import kotlin.test.*

class OnboardingPolicyTest {
    @Test fun backBlocksDuringSaveAndConfirmsLeavingProfileEditor() {
        for (step in 0..3) for (editing in listOf(false, true)) {
            assertEquals(OnboardingBackAction.BLOCK, onboardingBackAction(step, editing, true, false))
            assertEquals(OnboardingBackAction.BLOCK, onboardingBackAction(step, editing, true, true))
        }
        assertEquals(OnboardingBackAction.DISMISS_DISCARD, onboardingBackAction(1, true, false, true))
        assertEquals(OnboardingBackAction.CONFIRM_DISCARD, onboardingBackAction(1, true, false, false))
        assertEquals(OnboardingBackAction.PREVIOUS_STEP, onboardingBackAction(3, true, false, false))
        assertEquals(OnboardingBackAction.PREVIOUS_STEP, onboardingBackAction(2, false, false, false))
        assertEquals(OnboardingBackAction.PREVIOUS_STEP, onboardingBackAction(1, false, false, false))
        assertEquals(OnboardingBackAction.SYSTEM, onboardingBackAction(0, false, false, false))
    }

    @Test fun unchangedHistoricalDatesArePreservedWhenUpdatingPersonalDetails() {
        val original = PregnancyDating(DatingMethod.FUM, lmp = "2024-01-01", referenceDate = "2024-03-01", referenceWeeks = 8)
        val draft = PregnancyDating(DatingMethod.FUM, lmp = "2024-01-01")
        assertSame(original, profileDatingToSave(draft, original, ongoing = false))
        val ultrasound = PregnancyDating(DatingMethod.ULTRASOUND, referenceDate = "2024-03-01", referenceWeeks = 8)
        assertSame(ultrasound, profileDatingToSave(ultrasound.copy(referenceDays = 0), ultrasound, ongoing = false))
        assertNull(profileDatingToSave(ultrasound.copy(referenceDays = null), ultrasound, ongoing = false))
    }

    @Test fun pregnancyDateRangeCrossesYearsAndClampsToTheEndOfTheMonth() {
        assertEquals("2026-03-09".."2027-09-09", pregnancyDateRange("2026-12-09", allowFuture = true))
        assertEquals("2025-04-30".."2026-01-31", pregnancyDateRange("2026-01-31"))
        assertEquals("2024-02-29".."2025-08-30", pregnancyDateRange("2024-11-30", allowFuture = true))
    }

    @Test fun pregnancyDatesUseDifferentBoundsForDueAndPastDates() {
        val today = "2026-12-09"
        val fum = PregnancyDating(DatingMethod.FUM, lmp = "2026-03-09", dueDate = "2027-09-09")
        assertTrue(pregnancyDatesWithinRange(fum, null, today))
        assertFalse(pregnancyDatesWithinRange(fum.copy(lmp = "2026-03-08"), null, today))
        assertFalse(pregnancyDatesWithinRange(fum.copy(lmp = "2026-12-10"), null, today))
        assertFalse(pregnancyDatesWithinRange(fum.copy(dueDate = "2027-09-10"), null, today))
        assertFalse(pregnancyDatesWithinRange(fum.copy(dueDate = "2026-03-08"), null, today))
        assertFalse(pregnancyDatesWithinRange(fum.copy(dueDate = "2027-02-30"), null, today))
        for (method in listOf(DatingMethod.ULTRASOUND, DatingMethod.MEDICAL)) {
            val reference = PregnancyDating(method, referenceDate = today)
            assertTrue(pregnancyDatesWithinRange(reference, null, today))
            assertFalse(pregnancyDatesWithinRange(reference.copy(referenceDate = "2026-12-10"), null, today))
            assertFalse(pregnancyDatesWithinRange(reference.copy(referenceDate = "2026-03-08"), null, today))
        }
    }

    @Test fun savedDatesOutsideTheWindowCanStayButCannotBeNewlyEntered() {
        val today = "2026-12-09"
        val original = PregnancyDating(DatingMethod.FUM, lmp = "2024-03-01", dueDate = "2027-11-01")
        assertTrue(pregnancyDatesWithinRange(original, original, today))
        assertTrue(pregnancyDatesWithinRange(original.copy(dueDate = null), original, today))
        assertFalse(pregnancyDatesWithinRange(original.copy(dueDate = "2027-11-02"), original, today))
        assertFalse(pregnancyDatesWithinRange(original, null, today))
    }

    @Test fun newOrChangedDatesStillRequireAnOngoingPregnancy() {
        val original = PregnancyDating(DatingMethod.FUM, lmp = "2024-01-01")
        val changed = original.copy(lmp = "2026-10-01")
        assertNull(profileDatingToSave(changed, original, ongoing = false))
        assertNull(profileDatingToSave(changed, null, ongoing = false))
        assertSame(changed, profileDatingToSave(changed, original, ongoing = true))
        assertNull(profileDatingToSave(original.copy(method = DatingMethod.MEDICAL), original, ongoing = false))
    }
}
