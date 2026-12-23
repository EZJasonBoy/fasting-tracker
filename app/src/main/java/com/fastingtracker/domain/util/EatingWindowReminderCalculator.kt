package com.fastingtracker.domain.util

import java.time.Duration
import java.time.Instant

/**
 * Computed schedule for the single gentle eating-window transition alert (Spec v2.3).
 */
data class EatingWindowReminderSchedule(
    val triggerTime: Instant,
    val windowEndTime: Instant,
    val leadMinutes: Int,
    val planName: String,
    val lastCompletedEndTime: Instant
)

/**
 * Pure domain calculator for the opt-in Gentle Eating-Window Transition Alert (SPEC.md §3.5).
 */
object EatingWindowReminderCalculator {
    val SUPPORTED_LEAD_MINUTES: List<Int> = listOf(0, 15, 30, 60)
    const val DEFAULT_LEAD_MINUTES: Int = 30
    const val SHORT_WINDOW_GUARD_SECONDS: Long = 60L
    const val MINIMUM_FUTURE_DELAY_SECONDS: Long = 1L

    /**
     * Normalizes any persisted lead-time value to `[0, 15, 30, 60]`, falling back to `30m`.
     */
    fun normalizeLeadMinutes(raw: Int): Int {
        return if (raw in SUPPORTED_LEAD_MINUTES) raw else DEFAULT_LEAD_MINUTES
    }

    /**
     * Returns the single reminder schedule when eligible, or `null` when disabled, fasting,
     * missing history, on a `TARGET` plan without an eating window, or blocked by the
     * short-window (`<= lastEndedTime + 60s`) / stale (`<= now + 1s`) guards.
     */
    fun compute(
        enabled: Boolean,
        leadMinutes: Int,
        hasActiveSession: Boolean,
        lastCompletedEndTime: Instant?,
        selectedPlanName: String?,
        selectedPlanEatingHours: Int?,
        now: Instant
    ): EatingWindowReminderSchedule? {
        if (!enabled || hasActiveSession || lastCompletedEndTime == null || selectedPlanName == null) {
            return null
        }
        if (selectedPlanEatingHours == null || selectedPlanEatingHours <= 0) {
            return null
        }

        val normalizedLead = normalizeLeadMinutes(leadMinutes)
        val windowEndTime = lastCompletedEndTime.plusSeconds(selectedPlanEatingHours * 3600L)
        val triggerTime = windowEndTime.minusSeconds(normalizedLead * 60L)

        // Short-window guard: prevent firing right after a fast ends (e.g., 23:1 with 60m lead).
        if (Duration.between(lastCompletedEndTime, triggerTime).seconds <= SHORT_WINDOW_GUARD_SECONDS) {
            return null
        }

        // Stale guard: never schedule past or immediate retroactive reminders.
        if (Duration.between(now, triggerTime).seconds <= MINIMUM_FUTURE_DELAY_SECONDS) {
            return null
        }

        return EatingWindowReminderSchedule(
            triggerTime = triggerTime,
            windowEndTime = windowEndTime,
            leadMinutes = normalizedLead,
            planName = selectedPlanName,
            lastCompletedEndTime = lastCompletedEndTime
        )
    }
}
