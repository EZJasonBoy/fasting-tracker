package com.fastingtracker.domain.util

import com.fastingtracker.domain.model.FastingSession
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Distributes completed fasting sessions across local calendar days (`00:00-24:00`),
 * preserving exact total hours across midnight and multi-day extended fasts (`SPEC.md` §3.6).
 */
object DailyFastingDistributor {

    fun hoursByDay(
        sessions: List<FastingSession>,
        zone: ZoneId = ZoneId.systemDefault()
    ): Map<LocalDate, Double> {
        val result = mutableMapOf<LocalDate, Double>()
        for (session in sessions) {
            val end = session.endTime ?: continue
            if (!end.isAfter(session.startTime)) continue

            var cursor = session.startTime
            while (cursor.isBefore(end)) {
                val date = cursor.atZone(zone).toLocalDate()
                val nextMidnight = date.plusDays(1).atStartOfDay(zone).toInstant()
                val segEnd = if (end.isBefore(nextMidnight)) end else nextMidnight
                val segMillis = Duration.between(cursor, segEnd).toMillis().coerceAtLeast(0L)
                if (segMillis > 0L) {
                    result[date] = (result[date] ?: 0.0) + segMillis / 3_600_000.0
                }
                if (!segEnd.isAfter(cursor)) break
                cursor = segEnd
            }
        }
        return result
    }

    fun hoursForMonth(
        sessions: List<FastingSession>,
        month: YearMonth,
        zone: ZoneId = ZoneId.systemDefault()
    ): Map<LocalDate, Double> {
        return hoursByDay(sessions, zone).filterKeys { YearMonth.from(it) == month }
    }

    fun sessionsIntersectingMonth(
        sessions: List<FastingSession>,
        month: YearMonth,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<FastingSession> {
        val monthStart = month.atDay(1).atStartOfDay(zone).toInstant()
        val nextMonthStart = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
        return sessions.filter { session ->
            val end = session.endTime ?: return@filter false
            end.isAfter(session.startTime) &&
                session.startTime.isBefore(nextMonthStart) &&
                end.isAfter(monthStart)
        }
    }
}
