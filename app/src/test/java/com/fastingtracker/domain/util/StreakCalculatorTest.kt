package com.fastingtracker.domain.util

import com.fastingtracker.domain.model.FastingPhase
import com.fastingtracker.domain.model.FastingSession
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StreakCalculatorTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun sessionEndingOn(date: LocalDate, completed: Boolean = true): FastingSession {
        val start = date.atStartOfDay(zone).toInstant()
        return FastingSession(
            id = null,
            startTime = start,
            endTime = if (completed) start.plusSeconds(16 * 3600) else null,
            planId = 1L,
            initialPhase = FastingPhase.FASTING,
            mood = null,
            hunger = null,
            waterMl = null,
            notes = null,
            createdAt = start,
            updatedAt = start
        )
    }

    @Test
    fun `empty list returns 0`() {
        assertEquals(0, StreakCalculator.calculate(emptyList()))
    }

    @Test
    fun `only incomplete sessions return 0`() {
        val today = LocalDate.now()
        val sessions = listOf(sessionEndingOn(today, completed = false))
        assertEquals(0, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `single completed session today returns 1`() {
        val sessions = listOf(sessionEndingOn(LocalDate.now()))
        assertEquals(1, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `single completed session yesterday returns 1 (grace period)`() {
        val sessions = listOf(sessionEndingOn(LocalDate.now().minusDays(1)))
        assertEquals(1, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `last fast 2 days ago returns 0 (broken streak)`() {
        val sessions = listOf(sessionEndingOn(LocalDate.now().minusDays(2)))
        assertEquals(0, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `three consecutive days ending today returns 3`() {
        val today = LocalDate.now()
        val sessions = listOf(
            sessionEndingOn(today),
            sessionEndingOn(today.minusDays(1)),
            sessionEndingOn(today.minusDays(2))
        )
        assertEquals(3, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `streak breaks at gap`() {
        val today = LocalDate.now()
        val sessions = listOf(
            sessionEndingOn(today),
            sessionEndingOn(today.minusDays(1)),
            sessionEndingOn(today.minusDays(3)),
            sessionEndingOn(today.minusDays(4))
        )
        assertEquals(2, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `multiple sessions same day count as one`() {
        val today = LocalDate.now()
        val sessions = listOf(
            sessionEndingOn(today),
            sessionEndingOn(today),
            sessionEndingOn(today.minusDays(1))
        )
        assertEquals(2, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `unsorted input still produces correct streak`() {
        val today = LocalDate.now()
        val sessions = listOf(
            sessionEndingOn(today.minusDays(2)),
            sessionEndingOn(today),
            sessionEndingOn(today.minusDays(1))
        )
        assertEquals(3, StreakCalculator.calculate(sessions))
    }

    @Test
    fun `incomplete sessions are filtered out`() {
        val today = LocalDate.now()
        val sessions = listOf(
            sessionEndingOn(today),
            sessionEndingOn(today.minusDays(1), completed = false),
            sessionEndingOn(today.minusDays(1))
        )
        assertEquals(2, StreakCalculator.calculate(sessions))
    }

    private fun sessionRange(start: Instant, end: Instant?): FastingSession = FastingSession(
        id = null,
        startTime = start,
        endTime = end,
        planId = 1L,
        initialPhase = FastingPhase.FASTING,
        mood = null,
        hunger = null,
        waterMl = null,
        notes = null,
        createdAt = start,
        updatedAt = end ?: start
    )

    @Test
    fun `overnight daily fasts stay alive next morning instead of dropping to zero`() {
        val plus8 = java.time.ZoneOffset.ofHours(8)
        // Real-world regression: 17 consecutive days 2026-11-25..2026-12-11, latest ended Sat 12-12 10:12,
        // viewed Sun 12-13 09:16 before Saturday's overnight fast finishes.
        val sessions = (0L..16L).map { dayOffset ->
            val d = LocalDate.of(2026, 11, 25).plusDays(dayOffset)
            val start = d.atTime(13, 0).atZone(plus8).toInstant()
            val end = d.plusDays(1).atTime(10, 0).atZone(plus8).toInstant()
            sessionRange(start, end)
        }
        val sunday = LocalDate.of(2026, 12, 13)
        val result = StreakCalculator.evaluate(sessions, today = sunday, zone = plus8)
        assertEquals(17, result.currentStreak)
        assertEquals(17, result.longestStreak)

        // Single overnight 16:8 fast counts as 1 day, never inflated to 2
        val singleOvernight = listOf(
            sessionRange(
                LocalDate.of(2026, 12, 7).atTime(20, 0).atZone(plus8).toInstant(),
                LocalDate.of(2026, 12, 8).atTime(12, 0).atZone(plus8).toInstant()
            )
        )
        assertEquals(1, StreakCalculator.calculate(singleOvernight, today = LocalDate.of(2026, 12, 8), zone = plus8))
        assertEquals(1, StreakCalculator.calculate(singleOvernight, today = LocalDate.of(2026, 12, 9), zone = plus8))
        assertEquals(0, StreakCalculator.calculate(singleOvernight, today = LocalDate.of(2026, 12, 10), zone = plus8))
    }

    @Test
    fun `multi-day 48h and 72h extended fasts count accurate days and bridge refeed or active fasts`() {
        val utc = java.time.ZoneOffset.UTC

        // Single 48h fast = 2 days; single 72h fast = 3 days
        val fast48 = sessionRange(
            LocalDate.of(2026, 12, 7).atTime(18, 0).atZone(utc).toInstant(),
            LocalDate.of(2026, 12, 9).atTime(18, 0).atZone(utc).toInstant()
        )
        assertEquals(2, StreakCalculator.calculate(listOf(fast48), today = LocalDate.of(2026, 12, 9), zone = utc))

        val fast72 = sessionRange(
            LocalDate.of(2026, 12, 7).atTime(18, 0).atZone(utc).toInstant(),
            LocalDate.of(2026, 12, 10).atTime(18, 0).atZone(utc).toInstant()
        )
        assertEquals(3, StreakCalculator.calculate(listOf(fast72), today = LocalDate.of(2026, 12, 10), zone = utc))

        // 16:8 + 48h + 24h refeed + 16:8 -> stays continuous (4 days, no false break)
        val mixedChain = listOf(
            sessionRange(
                LocalDate.of(2026, 12, 7).atTime(20, 0).atZone(utc).toInstant(),
                LocalDate.of(2026, 12, 8).atTime(12, 0).atZone(utc).toInstant()
            ),
            sessionRange(
                LocalDate.of(2026, 12, 8).atTime(18, 0).atZone(utc).toInstant(),
                LocalDate.of(2026, 12, 10).atTime(18, 0).atZone(utc).toInstant()
            ),
            sessionRange(
                LocalDate.of(2026, 12, 11).atTime(18, 0).atZone(utc).toInstant(),
                LocalDate.of(2026, 12, 12).atTime(12, 0).atZone(utc).toInstant()
            )
        )
        assertEquals(4, StreakCalculator.calculate(mixedChain, today = LocalDate.of(2026, 12, 12), zone = utc))

        // Active 72h fast started Tue 18:00 keeps streak alive on Thu (2 days after last completed end)
        val prevCompleted = sessionRange(
            LocalDate.of(2026, 12, 7).atTime(20, 0).atZone(utc).toInstant(),
            LocalDate.of(2026, 12, 8).atTime(12, 0).atZone(utc).toInstant()
        )
        val activeExtended = sessionRange(
            LocalDate.of(2026, 12, 8).atTime(18, 0).atZone(utc).toInstant(),
            null
        )
        assertEquals(
            1,
            StreakCalculator.calculate(listOf(prevCompleted, activeExtended), today = LocalDate.of(2026, 12, 10), zone = utc)
        )
        assertEquals(
            0,
            StreakCalculator.calculate(listOf(prevCompleted), today = LocalDate.of(2026, 12, 10), zone = utc)
        )
    }

    @Test
    fun `longestStreak preserves historical 7-day achievement even after a break`() {
        val utc = java.time.ZoneOffset.UTC
        val oldWeek = (0L..7L).map { offset ->
            val d = LocalDate.of(2026, 11, 1).plusDays(offset)
            sessionRange(
                d.atTime(18, 0).atZone(utc).toInstant(),
                d.plusDays(1).atTime(12, 0).atZone(utc).toInstant()
            )
        }
        val result = StreakCalculator.evaluate(oldWeek, today = LocalDate.of(2026, 12, 13), zone = utc)
        assertEquals(0, result.currentStreak)
        assertEquals(8, result.longestStreak)
    }
}
