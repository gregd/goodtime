/**
 *     Goodtime Productivity
 *     Copyright (C) Adrian Cotfas
 *
 *     This program is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     This program is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.apps.adrcotfas.goodtime.main

import com.apps.adrcotfas.goodtime.common.Time.toLocalDateTime
import com.apps.adrcotfas.goodtime.data.model.Session
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.time.Duration.Companion.minutes

private const val MINUTES_IN_DAY = 24 * 60
private const val DAY_TIMELINE_END_HOUR = 22

/** A stretch of work within a day, in minutes since midnight. */
data class WorkBlock(
    val startMinute: Int,
    val endMinute: Int,
)

/** Today's work sessions; [workMinutes] includes the ones not visible in [workBlocks]. */
data class DayTimelineData(
    val dayStartMinute: Int,
    val workBlocks: List<WorkBlock> = emptyList(),
    val workMinutes: Long = 0,
    val is24HourFormat: Boolean = true,
)

/** The timeline of the day starting at [startOfToday], which is the workday start in epoch milliseconds. */
fun computeDayTimelineData(
    sessions: List<Session>,
    startOfToday: Long,
    secondOfDay: Int,
    is24HourFormat: Boolean,
): DayTimelineData {
    val workSessions = sessions.filter { it.isWork && !it.isArchived && it.timestamp >= startOfToday }
    return DayTimelineData(
        dayStartMinute = secondOfDay / 60,
        workBlocks = computeWorkBlocks(workSessions, day = toLocalDateTime(startOfToday).date, secondOfDay = secondOfDay),
        workMinutes = workSessions.sumOf { it.duration },
        is24HourFormat = is24HourFormat,
    )
}

/**
 * The minute of the day where the day timeline ends: 22:00,
 * or midnight if the workday starts at 22:00 or later.
 */
internal fun dayTimelineEndMinute(dayStartMinute: Int): Int {
    val endMinute = DAY_TIMELINE_END_HOUR * 60
    return if (dayStartMinute < endMinute) endMinute else MINUTES_IN_DAY
}

/**
 * The work sessions of [day] as blocks between the workday start and the end of the day timeline.
 * Sessions crossing one of these limits are trimmed; the ones outside are left out.
 */
fun computeWorkBlocks(
    sessions: List<Session>,
    day: LocalDate,
    secondOfDay: Int,
): List<WorkBlock> {
    val dayStartMinute = secondOfDay / 60
    val dayEndMinute = dayTimelineEndMinute(dayStartMinute)

    fun minuteOfDay(epochMillis: Long): Int {
        val dateTime = toLocalDateTime(epochMillis)
        return day.daysUntil(dateTime.date) * MINUTES_IN_DAY + dateTime.hour * 60 + dateTime.minute
    }

    return sessions
        .filter { it.isWork }
        .map {
            WorkBlock(
                startMinute = minuteOfDay(it.timestamp - it.duration.minutes.inWholeMilliseconds).coerceAtLeast(dayStartMinute),
                endMinute = minuteOfDay(it.timestamp).coerceAtMost(dayEndMinute),
            )
        }.filter { it.startMinute < it.endMinute }
        .sortedBy { it.startMinute }
}
