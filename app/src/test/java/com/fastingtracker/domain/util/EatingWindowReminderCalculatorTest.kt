package com.fastingtracker.domain.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class EatingWindowReminderCalculatorTest {

    private val now = Instant.ofEpochSecond(1_800_000_000L)

    @Test
    fun `normalizes unknown lead minutes to 30`() {
        assertEquals(listOf(0, 15, 30, 60), EatingWindowReminderCalculator.SUPPORTED_LEAD_MINUTES)
        assertEquals(0, EatingWindowReminderCalculator.normalizeLeadMinutes(0))
        assertEquals(15, EatingWindowReminderCalculator.normalizeLeadMinutes(15))
        assertEquals(30, EatingWindowReminderCalculator.normalizeLeadMinutes(30))
        assertEquals(60, EatingWindowReminderCalculator.normalizeLeadMinutes(60))
        assertEquals(30, EatingWindowReminderCalculator.normalizeLeadMinutes(45))
        assertEquals(30, EatingWindowReminderCalculator.normalizeLeadMinutes(-5))
    }

    @Test
    fun `returns null when disabled, active, missing history, or TARGET plan`() {
        val ended = now.minusSeconds(3600L)
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = false,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = ended,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = true,
                lastCompletedEndTime = ended,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = null,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = ended,
                selectedPlanName = "24h",
                selectedPlanEatingHours = null,
                now = now
            )
        )
    }

    @Test
    fun `computes exact trigger times for all four lead options`() {
        val expectedEnd = now.plusSeconds(8L * 3600L)
        listOf(0, 15, 30, 60).forEach { lead ->
            val schedule = EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = lead,
                hasActiveSession = false,
                lastCompletedEndTime = now,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
            assertNotNull(schedule)
            assertEquals(expectedEnd, schedule!!.windowEndTime)
            assertEquals(expectedEnd.minusSeconds(lead * 60L), schedule.triggerTime)
            assertEquals(lead, schedule.leadMinutes)
            assertEquals("16:8", schedule.planName)
            assertEquals(now, schedule.lastCompletedEndTime)
        }
    }

    @Test
    fun `enforces short-window guard and stale-trigger guard`() {
        // 23:1 with 60m lead => trigger == ended (<= ended + 60s)
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 60,
                hasActiveSession = false,
                lastCompletedEndTime = now,
                selectedPlanName = "23:1",
                selectedPlanEatingHours = 1,
                now = now
            )
        )
        // 23:1 with 30m lead => allowed
        assertNotNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = now,
                selectedPlanName = "23:1",
                selectedPlanEatingHours = 1,
                now = now
            )
        )
        // Stale trigger (10m in past)
        val staleEnded = now.minusSeconds(7L * 3600L + 40L * 60L)
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = staleEnded,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
        // Boundary: 1s in future => null; 2s in future => allowed
        val ended1s = now.minusSeconds(7L * 3600L + 30L * 60L - 1L)
        assertNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = ended1s,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
        val ended2s = now.minusSeconds(7L * 3600L + 30L * 60L - 2L)
        assertNotNull(
            EatingWindowReminderCalculator.compute(
                enabled = true,
                leadMinutes = 30,
                hasActiveSession = false,
                lastCompletedEndTime = ended2s,
                selectedPlanName = "16:8",
                selectedPlanEatingHours = 8,
                now = now
            )
        )
    }
}
