package com.fastingtracker.domain.model

import com.fastingtracker.domain.usecase.statistics.FastingProgress
import com.fastingtracker.presentation.home.CompletionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class ShareCardBuilderTest {

    private val epoch = Instant.EPOCH
    private val plan16 = Plan(
        id = 1L,
        name = "16:8",
        planType = PlanType.DAILY,
        fastingHours = 16,
        eatingHours = 8,
        isDefault = true,
        createdAt = epoch,
        updatedAt = epoch
    )
    private val plan24 = Plan(
        id = 5L,
        name = "24h",
        planType = PlanType.TARGET,
        fastingHours = 24,
        eatingHours = null,
        isDefault = true,
        createdAt = epoch,
        updatedAt = epoch
    )
    private val utc = ZoneOffset.UTC

    private fun makeSession(
        id: Long,
        start: Instant,
        end: Instant?,
        planId: Long,
        mood: Int? = null,
        notes: String? = null
    ) = FastingSession(
        id = id,
        startTime = start,
        endTime = end,
        planId = planId,
        initialPhase = FastingPhase.FASTING,
        mood = mood,
        hunger = null,
        waterMl = null,
        notes = notes,
        createdAt = start,
        updatedAt = end ?: start
    )

    @Test
    fun `inProgress freezes elapsed time and detects overtime`() {
        val start = Instant.parse("2025-12-10T00:00:00Z")
        val targetEnd = start.plusSeconds(16 * 3600L)

        // 13h 30m elapsed (Fat Burning, not goal reached)
        val midProgress = FastingProgress(
            progressPercent = 84,
            remainingTimeSeconds = 2 * 3600L + 1800L,
            elapsedTimeSeconds = 13 * 3600L + 1800L,
            currentPhase = FastingPhase.FASTING,
            targetMinutes = 16 * 60L,
            planName = plan16.name,
            phaseMilestone = FastingSubPhase.FAT_BURNING,
            startTime = start,
            expectedEndTime = targetEnd,
            isGoalReached = false,
            overtimeSeconds = 0L
        )
        val mid = ShareCardBuilder.inProgress(
            midProgress,
            plan16,
            currentStreak = 5,
            capturedAt = start.plusSeconds(13 * 3600L + 1800L)
        )
        assertEquals("16:8", mid.planName)
        assertEquals(FastingSubPhase.FAT_BURNING, mid.subPhase)
        assertFalse(mid.isGoalReached)
        assertEquals(0L, mid.overtimeSeconds)
        assertTrue(mid.supportsStreakToggle)
        assertFalse(mid.supportsMoodAndNotesToggle)

        // 18h 15m elapsed (Overtime, Deep Ketosis)
        val overElapsed = 18 * 3600L + 15 * 60L
        val overProgress = midProgress.copy(
            elapsedTimeSeconds = overElapsed,
            remainingTimeSeconds = 0L,
            progressPercent = 100,
            isGoalReached = true,
            overtimeSeconds = 2 * 3600L + 15 * 60L
        )
        val over = ShareCardBuilder.inProgress(
            overProgress,
            plan16,
            currentStreak = 0,
            capturedAt = start.plusSeconds(overElapsed)
        )
        assertTrue(over.isGoalReached)
        assertEquals(2 * 3600L + 15 * 60L, over.overtimeSeconds)
        assertEquals(FastingSubPhase.DEEP_KETOSIS, over.subPhase)
        assertFalse(over.supportsStreakToggle)
    }

    @Test
    fun `completed rejects active session and enforces privacy guards`() {
        val start = Instant.parse("2025-12-09T20:00:00Z")
        val active = makeSession(id = 1L, start = start, end = null, planId = 5L)
        assertNull(ShareCardBuilder.completed(active, plan24, currentStreak = 4))

        val withNotes = makeSession(
            id = 2L,
            start = start,
            end = start.plusSeconds(24 * 3600L + 1800L),
            planId = 5L,
            mood = 5,
            notes = "  Steady energy  "
        )
        val card = ShareCardBuilder.completed(withNotes, plan24, currentStreak = 7)
        assertNotNull(card)
        assertTrue(card!!.goalReached)
        assertEquals(FastingSubPhase.AUTOPHAGY, card.highestPhase)
        assertEquals("Steady energy", card.displayNotes)
        assertTrue(card.supportsMoodAndNotesToggle)
        assertTrue(card.supportsStreakToggle)

        // Default options keep mood & notes OFF
        val defaultOpts = ShareCardOptions()
        assertFalse(defaultOpts.showMoodAndNotes)
        assertTrue(defaultOpts.showTimeInfo)
        assertTrue(defaultOpts.showStreak)

        // Bare completed session with streak == 0 suppresses both toggles
        val bare = makeSession(
            id = 3L,
            start = start,
            end = start.plusSeconds(14 * 3600L),
            planId = 1L,
            mood = null,
            notes = "   "
        )
        val bareCard = ShareCardBuilder.completed(bare, plan16, currentStreak = 0)!!
        assertFalse(bareCard.goalReached)
        assertFalse(bareCard.supportsMoodAndNotesToggle)
        assertFalse(bareCard.supportsStreakToggle)

        val effective = bareCard.effectiveOptions(
            ShareCardOptions(showTimeInfo = true, showStreak = true, showMoodAndNotes = true)
        )
        assertFalse(effective.showStreak)
        assertFalse(effective.showMoodAndNotes)
    }

    @Test
    fun `weekly returns null on empty week and computes accurate 7-day metrics`() {
        val today = LocalDate.of(2025, 12, 10)
        assertNull(ShareCardBuilder.weekly(emptyList(), currentStreak = 0, today = today, zone = utc))

        val s1Start = LocalDate.of(2025, 12, 7).atTime(20, 0).toInstant(utc)
        val s2Start = LocalDate.of(2025, 12, 8).atTime(20, 0).toInstant(utc)
        val s3Start = LocalDate.of(2025, 12, 9).atTime(20, 0).toInstant(utc)
        val sessions = listOf(
            makeSession(id = 1, start = s1Start, end = s1Start.plusSeconds(16 * 3600L), planId = 1),
            makeSession(id = 2, start = s2Start, end = s2Start.plusSeconds(14 * 3600L), planId = 1),
            makeSession(id = 3, start = s3Start, end = s3Start.plusSeconds(20 * 3600L), planId = 2)
        )

        val weekly = ShareCardBuilder.weekly(sessions, currentStreak = 3, today = today, zone = utc)
        assertNotNull(weekly)
        assertEquals(7, weekly!!.days.size)
        // Calendar-day split: Dec 7=4h, Dec 8=16h, Dec 9=14h, Dec 10=16h (total 50h across 4 days)
        assertEquals(2, weekly.goalDaysCount) // Dec 8 (16h) and Dec 10 (16h)
        assertEquals(50.0, weekly.totalHours, 0.01)
        assertEquals(50.0 / 4.0, weekly.averageHours, 0.01)
        assertEquals(16.0, weekly.longestHours, 0.01)
        assertEquals(24.0, weekly.yAxisCeiling, 0.01)
        assertFalse(weekly.supportsMoodAndNotesToggle)
    }

    @Test
    fun `monthlyHeatmap returns null on empty month and computes month-scoped metrics`() {
        val decStart1 = LocalDate.of(2025, 12, 8).atTime(20, 0).toInstant(utc)
        val decStart2 = LocalDate.of(2025, 12, 10).atTime(20, 0).toInstant(utc)
        val sessions = listOf(
            makeSession(id = 1, start = decStart1, end = decStart1.plusSeconds(24 * 3600L), planId = 5),
            makeSession(id = 2, start = decStart2, end = decStart2.plusSeconds(16 * 3600L), planId = 1)
        )

        // November has 0 completed fasts -> null
        assertNull(
            ShareCardBuilder.monthlyHeatmap(
                sessions = sessions,
                displayedMonth = YearMonth.of(2025, 11),
                currentStreak = 2,
                zone = utc
            )
        )

        // December has 2 completed fasts split across 4 days (Dec 8=4h, Dec 9=20h, Dec 10=4h, Dec 11=12h)
        val dec = ShareCardBuilder.monthlyHeatmap(
            sessions = sessions,
            displayedMonth = YearMonth.of(2025, 12),
            currentStreak = 2,
            zone = utc
        )
        assertNotNull(dec)
        assertEquals(2, dec!!.completedCount)
        assertEquals(40.0, dec.totalHours, 0.01)
        assertEquals(20.0, dec.averageHours, 0.01)
        assertEquals(24.0, dec.longestHours, 0.01)
        assertEquals(4, dec.dailyHours.size)
    }

    @Test
    fun `CompletionSummary converts cleanly to share payload`() {
        val end = Instant.parse("2025-12-10T20:00:00Z")
        val start = end.minusSeconds(24 * 3600L)
        val summary = CompletionSummary(
            durationSeconds = 24 * 3600L,
            highestPhase = FastingSubPhase.AUTOPHAGY,
            updatedStreak = 12,
            goalReached = true,
            planName = "24h",
            completedSessionsCount = 15,
            mood = 5,
            startTime = start,
            endTime = end,
            notes = "Calm reset"
        )
        val payload = summary.toSharePayload()
        assertEquals("24h", payload.planName)
        assertEquals(start, payload.startTime)
        assertEquals(end, payload.endTime)
        assertTrue(payload.goalReached)
        assertEquals(FastingSubPhase.AUTOPHAGY, payload.highestPhase)
        assertEquals(12, payload.streakCount)
        assertEquals("Calm reset", payload.displayNotes)
        assertTrue(payload.supportsMoodAndNotesToggle)
    }
}
