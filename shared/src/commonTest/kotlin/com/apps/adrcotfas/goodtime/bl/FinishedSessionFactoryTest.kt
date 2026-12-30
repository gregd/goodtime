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
package com.apps.adrcotfas.goodtime.bl

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FinishedSessionFactoryTest {
    private fun data(
        startTime: Long,
        endTime: Long,
        timeSpentPaused: Long = 0,
        type: TimerType = TimerType.FOCUS,
    ) = DomainTimerData(
        isReady = true,
        runtime =
        TimerRuntimeState(
            startTime = startTime,
            endTime = endTime,
            timeSpentPaused = timeSpentPaused,
            type = type,
            state = TimerState.FINISHED,
        ),
    )

    @Test
    fun `sessions of up to 30 seconds are dropped`() {
        assertNull(
            FinishedSessionFactory.create(
                data = data(startTime = 0, endTime = 30_000),
                now = 1_000_000,
                elapsedRealtime = 30_000,
            ),
        )
    }

    @Test
    fun `a started minute counts once more than 30 seconds of it have passed`() {
        fun minutesFor(
            seconds: Int,
            pausedSeconds: Int = 0,
            type: TimerType = TimerType.FOCUS,
        ) = FinishedSessionFactory.durationMinutes(
            data(
                startTime = 0,
                endTime = seconds.seconds.inWholeMilliseconds,
                timeSpentPaused = pausedSeconds.seconds.inWholeMilliseconds,
                type = type,
            ).runtime,
        )

        assertEquals(0L, minutesFor(30))
        assertEquals(1L, minutesFor(31))
        assertEquals(1L, minutesFor(90))
        assertEquals(2L, minutesFor(91))
        assertEquals(25L, minutesFor(25 * 60 + 30))
        assertEquals(26L, minutesFor(25 * 60 + 31))
        // the pause is subtracted before rounding
        assertEquals(25L, minutesFor(26 * 60 + 30, pausedSeconds = 60))
        assertEquals(26L, minutesFor(26 * 60 + 31, pausedSeconds = 60))
        assertEquals(5L, minutesFor(5 * 60 + 30, type = TimerType.BREAK))
        assertEquals(6L, minutesFor(5 * 60 + 31, type = TimerType.BREAK))
    }

    @Test
    fun `focus session subtracts interruptions and converts to wall clock`() {
        val result =
            FinishedSessionFactory.create(
                data =
                data(
                    startTime = 0,
                    endTime = 25.minutes.inWholeMilliseconds,
                    timeSpentPaused = 5.minutes.inWholeMilliseconds,
                ),
                now = 2_000_000,
                elapsedRealtime = 25.minutes.inWholeMilliseconds,
                notes = "note",
            )

        assertNotNull(result)
        val (session, minutes) = result
        assertEquals(20L, minutes) // 25 focus - 5 paused
        assertEquals(20L, session.duration)
        assertEquals(5L, session.interruptions)
        // wall clock at end = now - elapsedRealtime + endTime = now
        assertEquals(2_000_000, session.timestamp)
        assertEquals("note", session.notes)
    }

    @Test
    fun `durationMinutes matches the saved duration for a restored finished session`() {
        val d =
            data(
                startTime = 0,
                endTime = 25.minutes.inWholeMilliseconds,
                timeSpentPaused = 5.minutes.inWholeMilliseconds,
            )
        val savedMinutes = FinishedSessionFactory.create(d, now = 0, elapsedRealtime = 0)!!.second

        // recomputing from the runtime alone (the restore path) yields the same value
        assertEquals(savedMinutes, FinishedSessionFactory.durationMinutes(d.runtime))
    }

    @Test
    fun `break session keeps interruptions out and full duration`() {
        val result =
            FinishedSessionFactory.create(
                data =
                data(
                    startTime = 0,
                    endTime = 10.minutes.inWholeMilliseconds,
                    timeSpentPaused = 2.minutes.inWholeMilliseconds,
                    type = TimerType.BREAK,
                ),
                now = 3_000_000,
                elapsedRealtime = 10.minutes.inWholeMilliseconds,
            )

        assertNotNull(result)
        val (session, minutes) = result
        assertEquals(10L, minutes)
        assertEquals(0L, session.interruptions)
        assertEquals(false, session.isWork)
    }
}
