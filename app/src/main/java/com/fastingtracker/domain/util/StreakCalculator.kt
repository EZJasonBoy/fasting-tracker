package com.fastingtracker.domain.util

import com.fastingtracker.domain.model.FastingSession
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class StreakResult(
    val currentStreak: Int,
    val longestStreak: Int
)

/**
 * Computes consecutive fasting streaks (`SPEC.md` §3.6):
 * - Contiguous chains bridge whenever `session.startDate <= chainMaxEndDate + 1d` (matching zero
 *   empty `0h` calendar days on the `00:00-24:00` split heatmap).
 * - Each completed session contributes its half-open span `[startDate, endDate)` (or `{startDate}`
 *   when same-day), so single overnight 16:8 = 1d, 24h = 1d, 48h = 2d, 72h = 3d.
 * - `currentStreak` stays alive when the latest chain ended yesterday/today OR an active session
 *   bridges seamlessly (`active.startDate <= latestEndDate + 1d`).
 */
object StreakCalculator {

    fun calculate(
        sessions: List<FastingSession>,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = evaluate(sessions, today, zone).currentStreak

    fun longest(
        sessions: List<FastingSession>,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = evaluate(sessions, LocalDate.now(zone), zone).longestStreak

    fun evaluate(
        sessions: List<FastingSession>,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): StreakResult {
        val completed = sessions
            .filter { it.endTime != null && it.endTime.isAfter(it.startTime) }
            .sortedWith(compareBy<FastingSession> { it.startTime }.thenBy { it.endTime })

        if (completed.isEmpty()) {
            return StreakResult(currentStreak = 0, longestStreak = 0)
        }

        val active = sessions
            .filter { it.endTime == null }
            .maxByOrNull { it.startTime }

        val chains = mutableListOf<MutableList<FastingSession>>()
        var chainMaxEndDate: LocalDate? = null

        for (session in completed) {
            val startDate = session.startTime.atZone(zone).toLocalDate()
            val effectiveEndDate = effectiveEndDate(session, zone)

            if (chains.isEmpty() || startDate.isAfter(chainMaxEndDate!!.plusDays(1))) {
                chains.add(mutableListOf(session))
                chainMaxEndDate = effectiveEndDate
            } else {
                chains.last().add(session)
                if (effectiveEndDate.isAfter(chainMaxEndDate)) {
                    chainMaxEndDate = effectiveEndDate
                }
            }
        }

        val chainCounts = chains.map { chainDays(it, zone) }
        val longestStreak = chainCounts.maxOrNull() ?: 0

        val latestEndDate = chainMaxEndDate!!
        val yesterday = today.minusDays(1)

        val isAliveByCompleted = !latestEndDate.isBefore(yesterday)
        val isAliveByActive = if (active != null) {
            val activeStartDate = active.startTime.atZone(zone).toLocalDate()
            !activeStartDate.isAfter(today.plusDays(1)) &&
                !activeStartDate.isAfter(latestEndDate.plusDays(1))
        } else {
            false
        }

        val currentStreak = if (isAliveByCompleted || isAliveByActive) {
            chainCounts.last()
        } else {
            0
        }

        return StreakResult(
            currentStreak = currentStreak,
            longestStreak = longestStreak
        )
    }

    /**
     * Last local calendar date that actually had `> 0` fasting duration in this completed session.
     * An exact `00:00:00` local midnight end boundary maps back to the preceding calendar date.
     */
    private fun effectiveEndDate(session: FastingSession, zone: ZoneId): LocalDate {
        val end = session.endTime!!
        val startDate = session.startTime.atZone(zone).toLocalDate()
        val endZoned = end.atZone(zone)
        val endDate = if (endZoned.toLocalTime() == LocalTime.MIDNIGHT) {
            endZoned.toLocalDate().minusDays(1)
        } else {
            endZoned.toLocalDate()
        }
        return if (endDate.isBefore(startDate)) startDate else endDate
    }

    private fun chainDays(chain: List<FastingSession>, zone: ZoneId): Int {
        val days = HashSet<LocalDate>()
        for (session in chain) {
            val d1 = session.startTime.atZone(zone).toLocalDate()
            val d2 = session.endTime!!.atZone(zone).toLocalDate()
            if (!d2.isAfter(d1)) {
                days.add(d1)
            } else {
                var cursor = d1
                while (cursor.isBefore(d2)) {
                    days.add(cursor)
                    cursor = cursor.plusDays(1)
                }
            }
        }
        return days.size
    }
}
