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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.apps.adrcotfas.goodtime.common.Time
import com.apps.adrcotfas.goodtime.common.formatOverview
import com.apps.adrcotfas.goodtime.stats.toFormattedHour
import com.apps.adrcotfas.goodtime.ui.ApplicationTheme
import goodtime_productivity.shared.generated.resources.Res
import goodtime_productivity.shared.generated.resources.main_day_timeline
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

private val hourLabelSteps = listOf(2, 3, 4, 6, 12)

private val barHeight = 32.dp
private val tickWidth = 1.5.dp
private val tickHeight = 6.dp
private val hourLabelSpacing = 4.dp
private val nowLineWidth = 1.5.dp
private val nowLineColor = Color(0xFFD50000)

/** All the full hours of the timeline, including its limits. */
internal fun dayTimelineTicks(dayStartMinute: Int): IntRange {
    val firstHour = (dayStartMinute + 59) / 60
    return firstHour..dayTimelineEndMinute(dayStartMinute) / 60
}

/** The full hours to label: every [step] hours, counting from the first full hour of the timeline. */
internal fun dayTimelineHours(
    dayStartMinute: Int,
    step: Int,
): List<Int> = (dayTimelineTicks(dayStartMinute) step step).toList()

/** The minute to mark as the current time or null if [minuteOfDay] is outside the timeline. */
internal fun dayTimelineNowMinute(
    minuteOfDay: Int,
    dayStartMinute: Int,
): Int? = minuteOfDay.takeIf { it in dayStartMinute..dayTimelineEndMinute(dayStartMinute) }

private fun hourLabel(
    hour: Int,
    is24HourFormat: Boolean,
) = (if (is24HourFormat) hour else hour % 24).toFormattedHour(is24HourFormat)

/** The width of the widest hour label, considering the hour format and the font scale. */
@Composable
private fun maxHourLabelWidth(
    ticks: IntRange,
    is24HourFormat: Boolean,
    style: TextStyle,
): Dp {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(textMeasurer, density, ticks, is24HourFormat, style) {
        val width = ticks.maxOf { textMeasurer.measure(hourLabel(it, is24HourFormat), style).size.width }
        with(density) { width.toDp() }
    }
}

private fun minuteOfDay(): Int = Time.currentDateTime().let { it.hour * 60 + it.minute }

/** The current local time in minutes since midnight, updated every minute while the screen is resumed. */
@Composable
private fun currentMinuteOfDay(): Int {
    val lifecycleOwner = LocalLifecycleOwner.current
    var currentMinute by remember { mutableIntStateOf(minuteOfDay()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                currentMinute = minuteOfDay()
                delay(MILLIS_IN_MINUTE - Clock.System.now().toEpochMilliseconds() % MILLIS_IN_MINUTE)
            }
        }
    }
    return currentMinute
}

/**
 * Today's work sessions on a bar spanning from the start of the workday to [dayTimelineEndMinute],
 * with a tick at every full hour and a line marking the current time.
 */
@Composable
fun DayTimelineSection(
    data: DayTimelineData,
    color: Color,
    modifier: Modifier = Modifier,
    currentMinute: Int = currentMinuteOfDay(),
) {
    val dayStartMinute = data.dayStartMinute
    val dayLength = (dayTimelineEndMinute(dayStartMinute) - dayStartMinute).toFloat()
    val ticks = dayTimelineTicks(dayStartMinute)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(textAlign = TextAlign.Center, color = color)
    val labelWidth = maxHourLabelWidth(ticks, data.is24HourFormat, labelStyle) + hourLabelSpacing

    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        Text(
            text = "${stringResource(Res.string.main_day_timeline)} · ${data.workMinutes.minutes.formatOverview()}",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style =
            MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.Medium,
                color = color,
            ),
        )
        BoxWithConstraints(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            val barWidth = maxWidth

            fun widthOf(minutes: Int): Dp = barWidth * (minutes / dayLength)

            fun positionOf(minute: Int): Dp = widthOf(minute - dayStartMinute)

            val labelStep = hourLabelSteps.firstOrNull { widthOf(it * 60) >= labelWidth } ?: hourLabelSteps.last()

            Box(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    // square bottom corners, for the first and the last tick to touch the bar
                    .clip(MaterialTheme.shapes.extraSmall.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)))
                    .background(color.copy(alpha = 0.15f)),
            ) {
                data.workBlocks.forEach { block ->
                    Box(
                        modifier =
                        Modifier
                            .offset(x = positionOf(block.startMinute))
                            .width(widthOf(block.endMinute - block.startMinute).coerceAtLeast(1.dp))
                            .fillMaxHeight()
                            .background(color),
                    )
                }
            }
            ticks.forEach { hour ->
                Box(
                    modifier =
                    Modifier
                        .padding(top = barHeight)
                        .offset(x = positionOf(hour * 60) - tickWidth / 2)
                        .width(tickWidth)
                        .height(tickHeight)
                        .background(color),
                )
            }
            dayTimelineHours(dayStartMinute, labelStep).forEach { hour ->
                Text(
                    modifier =
                    Modifier
                        .padding(top = barHeight + tickHeight)
                        .offset(x = positionOf(hour * 60) - labelWidth / 2)
                        .width(labelWidth),
                    text = hourLabel(hour, data.is24HourFormat),
                    softWrap = false,
                    style = labelStyle,
                )
            }
            dayTimelineNowMinute(currentMinute, dayStartMinute)?.let { minute ->
                Box(
                    modifier =
                    Modifier
                        .offset(x = positionOf(minute) - nowLineWidth / 2)
                        .width(nowLineWidth)
                        .height(barHeight)
                        .background(nowLineColor),
                )
            }
        }
    }
}

/** Whether content of [height] at the top of the container fits above the content centered in it. */
internal fun fitsAboveCentered(
    height: Int,
    containerHeight: Int,
    centeredHeight: Int,
    centeredOffset: Int,
): Boolean = height <= (containerHeight - centeredHeight) / 2 + minOf(centeredOffset, 0)

/**
 * Leaves the content out when it would overlap the content centered in the same container.
 * The parameters are lambdas, so that their changes affect only the layout.
 */
internal fun Modifier.hideUnlessAboveCentered(
    centeredHeight: Density.() -> Int,
    centeredOffset: () -> Int,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        if (fitsAboveCentered(placeable.height, constraints.maxHeight, centeredHeight(), centeredOffset())) {
            placeable.place(0, 0)
        }
    }
}

@Preview
@Composable
fun DayTimelineSectionPreview() {
    ApplicationTheme {
        DayTimelineSection(
            data =
            DayTimelineData(
                dayStartMinute = 7 * 60,
                workBlocks =
                listOf(
                    WorkBlock(7 * 60, 7 * 60 + 25),
                    WorkBlock(7 * 60 + 30, 7 * 60 + 55),
                    WorkBlock(9 * 60, 9 * 60 + 40),
                    WorkBlock(20 * 60, 21 * 60),
                ),
                workMinutes = 150,
            ),
            color = MaterialTheme.colorScheme.primary,
            currentMinute = 16 * 60 + 40,
        )
    }
}
