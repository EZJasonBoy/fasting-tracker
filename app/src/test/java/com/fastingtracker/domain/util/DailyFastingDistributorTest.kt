package com.fastingtracker.domain.util

import com.fastingtracker.domain.model.FastingPhase
import com.fastingtracker.domain.model.FastingSession
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class DailyFastingDistributorTest {

    private val utc: ZoneId = ZoneOffset.UTC
    private val plus8: ZoneId = ZoneOffset.ofHours(8)

    private fun session(start: Instant, end: Instant?): FastingSession = FastingSession(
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
    fun `splits overnight fast across local midnight preserving total hours`() {
        val start = LocalDateTime.of(2026, 12, 11, 13, 0).atZone(plus8).toInstant()
        val end = LocalDateTime.of(2026, 12, 12, 10, 0).atZone(plus8).toInstant()

        val map = DailyFastingDistributor.hoursByDay(listOf(session(start, end)), plus8)

        assertEquals(2, map.size)
        assertEquals(11.0, map[LocalDate.of(2026, 12, 11)]!!, 0.001)
        assertEquals(10.0, map[LocalDate.of(2026, 12, 12)]!!, 0.001)
        assertEquals(21.0, map.values.sum(), 0.001)
    }

    @Test
    fun `splits 72h extended fast evenly across 4 calendar days without exceeding 24h`() {
        val start = LocalDateTime.of(2026, 12, 7, 18, 0).atZone(utc).toInstant()
        val end = LocalDateTime.of(2026, 12, 10, 18, 0).atZone(utc).toInstant()

        val map = DailyFastingDistributor.hoursByDay(listOf(session(start, end)), utc)

        assertEquals(4, map.size)
        assertEquals(6.0, map[LocalDate.of(2026, 12, 7)]!!, 0.001)
        assertEquals(24.0, map[LocalDate.of(2026, 12, 8)]!!, 0.001)
        assertEquals(24.0, map[LocalDate.of(2026, 12, 9)]!!, 0.001)
        assertEquals(18.0, map[LocalDate.of(2026, 12, 10)]!!, 0.001)
        assertEquals(72.0, map.values.sum(), 0.001)
    }

    @Test
    fun `cross-month fast contributes hours to both months and intersects both`() {
        val start = LocalDateTime.of(2026, 11, 30, 13, 0).atZone(plus8).toInstant()
        val end = LocalDateTime.of(2026, 12, 1, 12, 30).atZone(plus8).toInstant()
        val sessions = listOf(session(start, end))

        val nov = DailyFastingDistributor.hoursForMonth(sessions, YearMonth.of(2026, 11), plus8)
        val dec = DailyFastingDistributor.hoursForMonth(sessions, YearMonth.of(2026, 12), plus8)

        assertEquals(11.0, nov[LocalDate.of(2026, 11, 30)]!!, 0.001)
        assertEquals(12.5, dec[LocalDate.of(2026, 12, 1)]!!, 0.001)
        assertEquals(1, DailyFastingDistributor.sessionsIntersectingMonth(sessions, YearMonth.of(2026, 11), plus8).size)
        assertEquals(1, DailyFastingDistributor.sessionsIntersectingMonth(sessions, YearMonth.of(2026, 12), plus8).size)
    }

    @Test
    fun `active sessions and exact midnight boundary produce zero spillover`() {
        val start = LocalDateTime.of(2026, 12, 7, 8, 0).atZone(utc).toInstant()
        val exactMidnight = LocalDateTime.of(2026, 12, 8, 0, 0).atZone(utc).toInstant()
        val activeStart = LocalDateTime.of(2026, 12, 8, 12, 0).atZone(utc).toInstant()

        val map = DailyFastingDistributor.hoursByDay(
            listOf(session(start, exactMidnight), session(activeStart, null)),
            utc
        )

        assertEquals(1, map.size)
        assertEquals(16.0, map[LocalDate.of(2026, 12, 7)]!!, 0.001)
    }
}
