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

import com.apps.adrcotfas.goodtime.common.toEpochMilliseconds
import com.apps.adrcotfas.goodtime.data.model.Session
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DayTimelineTest {
    private val day = LocalDate(2025, 12, 1)
    private val sixAm = 6 * 60 * 60

    private fun session(
        end: LocalDateTime,
        duration: Long,
        isWork: Boolean = true,
    ) = Session.create(timestamp = end.toEpochMilliseconds(), duration = duration, interruptions = 0, label = "", isWork = isWork)

    @Test
    fun workBlocksAreSortedAndSkipBreaks() {
        val sessions =
            listOf(
                session(LocalDateTime(2025, 12, 1, 9, 40), 40),
                session(LocalDateTime(2025, 12, 1, 7, 30), 5, isWork = false),
                session(LocalDateTime(2025, 12, 1, 7, 25), 25),
            )
        assertEquals(
            listOf(WorkBlock(7 * 60, 7 * 60 + 25), WorkBlock(9 * 60, 9 * 60 + 40)),
            computeWorkBlocks(sessions, day, sixAm),
        )
    }

    @Test
    fun workBlocksAreTrimmedToTheDay() {
        val sessions =
            listOf(
                session(LocalDateTime(2025, 12, 1, 5, 50), 25),
                session(LocalDateTime(2025, 12, 1, 6, 10), 25),
                session(LocalDateTime(2025, 12, 1, 22, 15), 25),
                session(LocalDateTime(2025, 12, 1, 23, 0), 25),
            )
        assertEquals(
            listOf(WorkBlock(6 * 60, 6 * 60 + 10), WorkBlock(21 * 60 + 50, 22 * 60)),
            computeWorkBlocks(sessions, day, sixAm),
        )
    }

    @Test
    fun workBlocksEndAtMidnightWhenTheWorkdayStartsLate() {
        val sessions =
            listOf(
                session(LocalDateTime(2025, 12, 1, 23, 30), 25),
                session(LocalDateTime(2025, 12, 2, 0, 15), 25),
            )
        assertEquals(
            listOf(WorkBlock(23 * 60 + 5, 23 * 60 + 30), WorkBlock(23 * 60 + 50, 24 * 60)),
            computeWorkBlocks(sessions, day, 23 * 60 * 60),
        )
    }

    @Test
    fun dayTimelineLabelsEverySecondHourFromTheStartOfTheDay() {
        assertEquals(listOf(7, 9, 11, 13, 15, 17, 19, 21), dayTimelineHours(7 * 60, step = 2))
        assertEquals(listOf(6, 8, 10, 12, 14, 16, 18, 20, 22), dayTimelineHours(6 * 60, step = 2))
        assertEquals(listOf(22, 24), dayTimelineHours(22 * 60, step = 2))
    }

    @Test
    fun dayTimelineLabelsKeepLargerStepsBetweenThem() {
        assertEquals(listOf(7, 10, 13, 16, 19, 22), dayTimelineHours(7 * 60, step = 3))
        assertEquals(listOf(6, 10, 14, 18, 22), dayTimelineHours(6 * 60, step = 4))
        assertEquals(listOf(21), dayTimelineHours(21 * 60, step = 3))
    }

    @Test
    fun dayTimelineStartingWithinAnHourBeginsWithTheNextOne() {
        assertEquals(7..22, dayTimelineTicks(6 * 60 + 30))
        assertEquals(listOf(7, 9, 11, 13, 15, 17, 19, 21), dayTimelineHours(6 * 60 + 30, step = 2))
        assertEquals(listOf(24), dayTimelineHours(23 * 60 + 30, step = 2))
    }

    @Test
    fun dayTimelineShowsTheCurrentTimeOnlyWithinItsLimits() {
        val dayStart = 7 * 60
        assertEquals(null, dayTimelineNowMinute(dayStart - 1, dayStart))
        assertEquals(dayStart, dayTimelineNowMinute(dayStart, dayStart))
        assertEquals(16 * 60 + 40, dayTimelineNowMinute(16 * 60 + 40, dayStart))
        assertEquals(22 * 60, dayTimelineNowMinute(22 * 60, dayStart))
        assertEquals(null, dayTimelineNowMinute(22 * 60 + 1, dayStart))
    }

    @Test
    fun totalTimeCountsTodaysWorkIncludingTheHiddenPart() {
        val sessions =
            listOf(
                session(LocalDateTime(2025, 12, 1, 5, 50), 25),
                session(LocalDateTime(2025, 12, 1, 6, 0), 10),
                session(LocalDateTime(2025, 12, 1, 9, 30), 30),
                session(LocalDateTime(2025, 12, 1, 9, 40), 10, isWork = false),
                session(LocalDateTime(2025, 12, 1, 10, 30), 30).copy(isArchived = true),
                session(LocalDateTime(2025, 12, 1, 23, 0), 40),
                session(LocalDateTime(2025, 12, 2, 0, 30), 20),
            )
        assertEquals(
            DayTimelineData(
                dayStartMinute = 6 * 60,
                workBlocks = listOf(WorkBlock(9 * 60, 9 * 60 + 30)),
                workMinutes = 100,
                is24HourFormat = false,
            ),
            computeDayTimelineData(
                sessions = sessions,
                startOfToday = LocalDateTime(2025, 12, 1, 6, 0).toEpochMilliseconds(),
                secondOfDay = sixAm,
                is24HourFormat = false,
            ),
        )
    }

    @Test
    fun dayTimelineIsHiddenWhenItWouldOverlapTheTimer() {
        assertTrue(fitsAboveCentered(height = 100, containerHeight = 600, centeredHeight = 400, centeredOffset = 0))
        assertFalse(fitsAboveCentered(height = 101, containerHeight = 600, centeredHeight = 400, centeredOffset = 0))
        assertFalse(fitsAboveCentered(height = 100, containerHeight = 600, centeredHeight = 400, centeredOffset = -1))
        assertTrue(fitsAboveCentered(height = 100, containerHeight = 600, centeredHeight = 400, centeredOffset = 50))
    }
}
