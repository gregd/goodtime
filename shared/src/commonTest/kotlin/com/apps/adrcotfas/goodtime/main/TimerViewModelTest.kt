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

import app.cash.turbine.test
import co.touchlab.kermit.Logger
import co.touchlab.kermit.StaticConfig
import com.apps.adrcotfas.goodtime.bl.BreakBudgetManager
import com.apps.adrcotfas.goodtime.bl.FinishedSessionsHandler
import com.apps.adrcotfas.goodtime.bl.StreakManager
import com.apps.adrcotfas.goodtime.bl.TimerManager
import com.apps.adrcotfas.goodtime.bl.TimerStateRestoration
import com.apps.adrcotfas.goodtime.bl.TimerType
import com.apps.adrcotfas.goodtime.common.formatTimeOfDay
import com.apps.adrcotfas.goodtime.common.toEpochMilliseconds
import com.apps.adrcotfas.goodtime.data.local.LocalDataRepository
import com.apps.adrcotfas.goodtime.data.local.LocalDataRepositoryImpl
import com.apps.adrcotfas.goodtime.data.model.Label
import com.apps.adrcotfas.goodtime.data.model.Session
import com.apps.adrcotfas.goodtime.data.model.TimerProfile
import com.apps.adrcotfas.goodtime.data.model.TimerProfile.Companion.DEFAULT_WORK_DURATION
import com.apps.adrcotfas.goodtime.data.settings.SettingsRepository
import com.apps.adrcotfas.goodtime.data.settings.updateTimerStyle
import com.apps.adrcotfas.goodtime.fakes.FakeEventListener
import com.apps.adrcotfas.goodtime.fakes.FakeInstallDateProvider
import com.apps.adrcotfas.goodtime.fakes.FakeLabelDao
import com.apps.adrcotfas.goodtime.fakes.FakeSessionDao
import com.apps.adrcotfas.goodtime.fakes.FakeSettingsRepository
import com.apps.adrcotfas.goodtime.fakes.FakeTimeFormatProvider
import com.apps.adrcotfas.goodtime.fakes.FakeTimeProvider
import com.apps.adrcotfas.goodtime.fakes.FakeTimerProfileDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Guards the split of the ticking time out of [TimerUiState] (review point #30): only the
 * display/idle time may tick per second; [TimerUiState] itself must stay stable while running.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimerViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher + Job())
    private val timeProvider = FakeTimeProvider()
    private val logger = Logger(StaticConfig())

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var localDataRepo: LocalDataRepository
    private lateinit var timerManager: TimerManager
    private lateinit var viewModel: TimerViewModel

    private val defaultDuration = DEFAULT_WORK_DURATION.minutes.inWholeMilliseconds

    @BeforeTest
    fun setup() = runTest(testDispatcher) {
        Dispatchers.setMain(testDispatcher)
        timeProvider.elapsedRealtime = 0L
        settingsRepo = FakeSettingsRepository()
        localDataRepo =
            LocalDataRepositoryImpl(
                sessionDao = FakeSessionDao(),
                labelDao = FakeLabelDao(),
                timerProfileDao = FakeTimerProfileDao(),
                settingsRepo = settingsRepo,
                coroutineScope = testScope,
            )
        localDataRepo.updateDefaultLabel(Label.defaultLabel())

        timerManager =
            TimerManager(
                localDataRepo = localDataRepo,
                settingsRepo = settingsRepo,
                listeners = listOf(FakeEventListener()),
                timeProvider = timeProvider,
                finishedSessionsHandler =
                FinishedSessionsHandler(testScope, localDataRepo, settingsRepo, logger),
                breakBudgetManager = BreakBudgetManager(settingsRepo, timeProvider, testScope, logger),
                streakManager = StreakManager(settingsRepo, timeProvider, testScope, logger),
                log = logger,
                coroutineScope = testScope,
                timerStateRestoration = TimerStateRestoration(settingsRepo, timeProvider, logger),
            )
        timerManager.setup()
        viewModel =
            TimerViewModel(
                timerManager,
                timeProvider,
                settingsRepo,
                localDataRepo,
                FakeInstallDateProvider(),
                FakeTimeFormatProvider(),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `displayTime ticks down while running`() = runTest(testDispatcher) {
        timerManager.start(TimerType.FOCUS)
        viewModel.displayTime.test {
            var first = awaitItem()
            while (first == 0L) first = awaitItem() // skip the StateFlow seed
            assertEquals(defaultDuration, first)

            timeProvider.elapsedRealtime += 60_000
            advanceTimeBy(60_000)
            assertEquals(defaultDuration - 60_000, awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `timerUiState does not re-emit on a one-second tick while running`() = runTest(testDispatcher) {
        timerManager.start(TimerType.FOCUS)
        viewModel.timerUiState.test {
            var state = awaitItem()
            while (!state.isActive) state = awaitItem() // reach the running snapshot

            // A second passes: the display ticks, but the stable state must not re-emit.
            timeProvider.elapsedRealtime += 1_000
            advanceTimeBy(1_000)
            expectNoEvents()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `sessionEndTime is stable while running and follows added minutes and pauses`() = runTest(testDispatcher) {
        val wallClockAtStart = 100.days.inWholeMilliseconds
        timeProvider.wallClock = wallClockAtStart

        fun advanceBy(millis: Long) {
            timeProvider.wallClock = timeProvider.wallClock!! + millis
            timeProvider.elapsedRealtime += millis
            advanceTimeBy(millis)
        }

        fun endTimeWithExtraMinutes(minutes: Int) = formatTimeOfDay(wallClockAtStart + defaultDuration + minutes.minutes.inWholeMilliseconds)

        viewModel.sessionEndTime.test {
            assertNull(awaitItem())

            timerManager.start(TimerType.FOCUS)
            assertEquals(endTimeWithExtraMinutes(0), awaitItem())

            advanceBy(60_000)
            expectNoEvents()

            viewModel.addOneMinute()
            assertEquals(endTimeWithExtraMinutes(1), awaitItem())

            viewModel.toggleTimer() // pause
            expectNoEvents()
            advanceBy(60_000)
            assertEquals(endTimeWithExtraMinutes(2), awaitItem())

            viewModel.toggleTimer() // resume
            expectNoEvents()

            viewModel.resetTimer()
            assertNull(awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `sessionEndTime is missing for a count-up focus but not for its break`() = runTest(testDispatcher) {
        val countUpLabel =
            Label(name = "flow", useDefaultTimeProfile = false, timerProfile = TimerProfile(isCountdown = false, workBreakRatio = 3))
        localDataRepo.insertLabel(countUpLabel)
        settingsRepo.update { it.copy(labelName = countUpLabel.name) }

        viewModel.sessionEndTime.test {
            assertNull(awaitItem())

            timerManager.start(TimerType.FOCUS)
            timeProvider.elapsedRealtime += 30.minutes.inWholeMilliseconds
            advanceTimeBy(30.minutes.inWholeMilliseconds)
            expectNoEvents()

            viewModel.skip()
            assertEquals(formatTimeOfDay(40.minutes.inWholeMilliseconds), awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `count-up actions follow the break budget and session type`() = runTest(testDispatcher) {
        val countUpLabel =
            Label(name = "flow", useDefaultTimeProfile = false, timerProfile = TimerProfile(isCountdown = false, workBreakRatio = 3))
        localDataRepo.insertLabel(countUpLabel)
        settingsRepo.update { it.copy(labelName = countUpLabel.name) }

        timerManager.start(TimerType.FOCUS)
        viewModel.timerUiState.test {
            var state = awaitItem()
            while (!state.isActive) state = awaitItem()
            assertTrue(state.canPause)
            assertFalse(state.canAddMinute)
            assertFalse(state.canSkip)

            val almostOneMinuteOfBudget = (3.minutes - 1.seconds).inWholeMilliseconds
            timeProvider.elapsedRealtime += almostOneMinuteOfBudget
            advanceTimeBy(almostOneMinuteOfBudget)
            expectNoEvents()

            timeProvider.elapsedRealtime += 1_000
            advanceTimeBy(1_000)
            assertTrue(awaitItem().canSkip)

            viewModel.skip()
            state = awaitItem()
            while (!state.isBreak) state = awaitItem()
            assertFalse(state.canPause)
            assertTrue(state.canSkip)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `askForReviewIfEligible gates on session count and throttles repeat asks`() = runTest(testDispatcher) {
        timeProvider.wallClock = 100.days.inWholeMilliseconds

        viewModel.askForReviewIfEligible()
        assertFalse(settingsRepo.settings.first().shouldAskForReview, "should not ask with too few sessions")

        repeat(10) {
            localDataRepo.insertSession(
                Session.create(
                    timestamp = timeProvider.now(),
                    duration = 25,
                    interruptions = 0,
                    label = Label.DEFAULT_LABEL_NAME,
                    isWork = true,
                ),
            )
        }
        viewModel.askForReviewIfEligible()
        assertTrue(settingsRepo.settings.first().shouldAskForReview, "should ask once eligible")

        settingsRepo.update { it.copy(shouldAskForReview = false) }
        timeProvider.wallClock = timeProvider.wallClock!! + 1.days.inWholeMilliseconds
        viewModel.askForReviewIfEligible()
        assertFalse(settingsRepo.settings.first().shouldAskForReview, "should throttle a recent ask")

        timeProvider.wallClock = timeProvider.wallClock!! + 30.days.inWholeMilliseconds
        viewModel.askForReviewIfEligible()
        assertTrue(settingsRepo.settings.first().shouldAskForReview, "should ask again after the throttle window")
    }

    @Test
    fun `dayTimeline follows the setting, the sessions and the workday start`() = runTest(testDispatcher) {
        fun workSession(
            hour: Int,
            duration: Long,
        ) = Session.create(
            timestamp = LocalDateTime(2025, 12, 1, hour, 0).toEpochMilliseconds(),
            duration = duration,
            interruptions = 0,
            label = Label.DEFAULT_LABEL_NAME,
            isWork = true,
        )
        timeProvider.wallClock = LocalDateTime(2025, 12, 1, 23, 0).toEpochMilliseconds()
        settingsRepo.update { it.copy(workdayStart = 7 * 60 * 60) }
        localDataRepo.insertSession(workSession(hour = 6, duration = 20))
        val id = localDataRepo.insertSession(workSession(hour = 9, duration = 25))

        viewModel.dayTimeline.test {
            assertNull(awaitItem())
            expectNoEvents()

            settingsRepo.updateTimerStyle { it.copy(showDayTimeline = true) }
            assertEquals(DayTimelineData(7 * 60, listOf(WorkBlock(8 * 60 + 35, 9 * 60)), workMinutes = 25), awaitItem())

            localDataRepo.updateSession(id, workSession(hour = 9, duration = 30))
            assertEquals(DayTimelineData(7 * 60, listOf(WorkBlock(8 * 60 + 30, 9 * 60)), workMinutes = 30), awaitItem())

            settingsRepo.update { it.copy(workdayStart = 5 * 60 * 60) }
            assertEquals(50, awaitItem()?.workMinutes)

            localDataRepo.deleteAllSessions()
            assertEquals(DayTimelineData(5 * 60), awaitItem())

            settingsRepo.updateTimerStyle { it.copy(showDayTimeline = false) }
            assertNull(awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `dayTimeline starts over when a new day begins`() = runTest(testDispatcher) {
        fun advanceBy(millis: Long) {
            timeProvider.wallClock = timeProvider.wallClock!! + millis
            advanceTimeBy(millis)
        }

        val sessionEnd = LocalDateTime(2025, 12, 2, 4, 58, 30).toEpochMilliseconds()
        timeProvider.wallClock = sessionEnd
        settingsRepo.update { it.copy(workdayStart = 5 * 60 * 60) }
        settingsRepo.updateTimerStyle { it.copy(showDayTimeline = true) }
        localDataRepo.insertSession(
            Session.create(
                timestamp = sessionEnd,
                duration = 25,
                interruptions = 0,
                label = Label.DEFAULT_LABEL_NAME,
                isWork = true,
            ),
        )

        viewModel.dayTimeline.test {
            var data = awaitItem()
            while (data == null) data = awaitItem()
            assertEquals(25, data.workMinutes)

            advanceBy(60_000)
            expectNoEvents()

            advanceBy(60_000)
            assertEquals(DayTimelineData(5 * 60), awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `idleTime is measured from the finish time`() = runTest(testDispatcher) {
        timerManager.start(TimerType.FOCUS)
        timeProvider.elapsedRealtime = defaultDuration
        timerManager.finish()

        assertEquals(0L, viewModel.currentIdleTime())
        assertTrue(viewModel.isWithinInactivityTimeout())

        timeProvider.elapsedRealtime += 5_000
        assertEquals(5_000L, viewModel.currentIdleTime())
    }
}
