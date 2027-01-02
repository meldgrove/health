package io.github.meldgrove.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.State
import io.github.meldgrove.health.core.Trend
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.runs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the clock shows, in whole minutes. Not the time since midnight: a day can have 23 or 25 hours. */
fun minuteOfDay(time: Long, zone: ZoneId = ZoneId.systemDefault()): Int = Instant.ofEpochMilli(time).atZone(zone).toLocalTime().toSecondOfDay() / 60

/** "by now", or "by 14:00" if nothing newer has arrived for an hour. */
private fun Snapshot.by(measure: Measure): String {
    val until = when (measure) { Measure.STEPS -> steps?.until; Measure.EFFORT -> effort.until; else -> null } ?: return ""
    val now = minuteOfDay(System.currentTimeMillis())
    return if (now - until <= 60) " by now" else " by %02d:%02d".format(until / 60 % 24, until % 60)
}

/** When the clock shows this [hour] today. Not hours since midnight: a day can have 23 or 25. 24 is the next midnight. */
private fun Snapshot.at(hour: Int) = today.plusDays(hour / 24L).atTime(hour % 24, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** "Shorter than usual", "Fewer than usual by now". Null without a value or a usual range. */
fun Snapshot.word(measure: Measure): String? = check.state(measure)?.let { measure.word(it) + by(measure) }

fun Snapshot.differs(measure: Measure): Boolean = check.state(measure).let { it != null && it != State.USUAL }

fun Snapshot.usually(measure: Measure): String =
    if (!measure.comparable) "So far today" else check.usual(measure)?.let { "Usually ${measure.range(it)}" + by(measure) } ?: "What is usual shows after ${Usual.ENOUGH} days with the same device"

/** "42.2 % on 27 Dec". */
fun Snapshot.last(measure: Measure): String = when (measure) {
    Measure.BLOOD_PRESSURE -> bloodPressure.firstOrNull { it.day < today }?.let { it.text to it.day }
    else -> check.last(measure)?.let { (day, value) -> measure.text(value) to day }
}?.let { (text, day) -> "$text on ${day.text(today)}" } ?: if (since != null) "None in the last 2 years" else if (measure == Measure.SKIN) "Shows after ${Usual.ENOUGH} nights" else "None so far"

val BloodPressure.text get() = BloodPressure.text(upper, lower)

/** The newest reading, if it is from today. */
val Snapshot.pressure get() = bloodPressure.firstOrNull()?.takeIf { it.day == today }

/** Upper and lower blood pressure, each as the average of a day. */
fun Snapshot.pressure(period: Period, end: LocalDate = today): Pair<Trend, Trend> =
    bloodPressure.associate { it.day to it.source }.let { sources ->
        fun trend(part: (BloodPressure) -> Double) = Trend.of(BloodPressure.average(bloodPressure, part), period, today, sources = sources, end = end)
        trend { it.upper } to trend { it.lower }
    }

/** Null unless there are both. */
fun pressure(upper: Double?, lower: Double?): String? = if (upper == null || lower == null) null else BloodPressure.text(upper, lower)

const val USUAL_DAY_SLOT = 20

/** Heart rate since the evening before, with sleep and activities below it. [usual]: what is usual at each time, in slots of [USUAL_DAY_SLOT] minutes. */
@Composable
fun PulseChart(data: Snapshot, height: Dp, touch: Touch?, usual: List<Usual?>? = null) {
    val runs = remember(data) { runs(data.heartRate) }
    val until = data.at(24)
    val length = until - data.chartFrom
    val night = data.nights[data.today]
    val newest = data.heartRate.lastOrNull()
    val title = "Heart rate since ${clock(data.chartFrom)}. " + if (newest == null) "No values." else "Last value ${number(newest.value)} at ${clock(newest.start)}."
    Chart(title, height, touch, axis = 36.dp, right = 30.dp) {
        fun x(time: Long) = (time - data.chartFrom).toFloat() / length * wide
        val scale = Scale(minOf(40.0, (data.heartRate.minOfOrNull { it.value } ?: 60.0) - 5), maxOf(160.0, (data.heartRate.maxOfOrNull { it.value } ?: 0.0) + 5), plot, 0f)
        listOf(50.0, 100.0, 150.0).forEach { grid(scale.y(it), number(it)) }
        if (usual != null) band(
            generateSequence(data.chartFrom) { it + USUAL_DAY_SLOT * MINUTE }.takeWhile { it <= until }.map { time ->
                usual[minuteOfDay(time) / USUAL_DAY_SLOT]?.let { Triple(x(time), scale.y(it.high), scale.y(it.low)) }
            }.toList(),
            colors.heart,
        )
        for (run in runs) line(run.map { Offset(x(it.start), scale.y(it.value)) }, colors.heart)
        newest?.let { end(Offset(x(it.start), scale.y(it.value)), colors.heart) }
        if (newest == null) write("No values yet", wide / 2, plot / 2)
        val strip = plot + 4.dp.toPx()
        val tall = 9.dp.toPx()
        if (night != null) {
            if (!night.staged) drawRect(colors.sleep, Offset(x(night.start), strip), Size(x(night.end) - x(night.start), tall))
            else for (it in night.stages) drawRect(colors.of(it.kind), Offset(x(it.start), strip), Size(x(it.end) - x(it.start), tall))
        }
        for (it in data.activities) if (it.session.end > data.chartFrom) bar(x(it.session.start), strip, maxOf(4.dp.toPx(), x(it.session.end) - x(it.session.start)), tall, colors.heart, 2.dp)
        for (hour in 0..18 step 6) write("%02d:00".format(hour), x(data.at(hour)), strip + tall + 3.dp.toPx())
    }
}

/** The chosen time with what happened then, and the heart rate. */
fun Snapshot.pulseAt(touch: Offset): Pair<String, String?> {
    val time = chartFrom + (touch.x * (at(24) - chartFrom)).toLong()
    if (time > System.currentTimeMillis()) return "${clock(time)} · later today" to null
    val during = activities.find { time >= it.session.start && time < it.session.end }?.name
        ?: nights[today]?.stages?.find { time >= it.start && time < it.end }?.kind?.title
    return listOfNotNull(clock(time), during).joinToString(" · ") to closest(runs(heartRate), time)?.let { Measure.HEART_RATE.text(it.value) }
}

private const val FIRST_HOUR = 5

/** How the steps of today add up, in front of what is usual at each time. */
@Composable
fun StepsChart(data: Snapshot, height: Dp, touch: Touch?) {
    val steps = data.steps ?: return
    val slots = remember(data) { (FIRST_HOUR * 60..24 * 60 step 30).map { it to steps.usual(it) } }
    Chart("Steps through the day: ${data.check.value(Measure.STEPS)?.let(Measure.STEPS::text)}. ${data.usually(Measure.STEPS)}", height, touch, right = 34.dp) {
        fun x(minute: Int) = (minute - FIRST_HOUR * 60f) / ((24 - FIRST_HOUR) * 60) * wide
        val now = steps.at(data.today, steps.until) ?: 0.0
        val high = maxOf(now, slots.maxOf { it.second?.high ?: 0.0 }, 1000.0) * 1.08
        val scale = Scale(0.0, high, plot, 0f)
        grid(scale.y(0.0))
        val step = listOf(500.0, 1000.0, 2000.0, 5000.0, 10_000.0).find { high / it < 3.5 } ?: 20_000.0
        generateSequence(step) { it + step }.takeWhile { it < high }.forEach { grid(scale.y(it), Measure.STEPS.short(it)) }
        band(slots.map { (minute, usual) -> usual?.let { Triple(x(minute), scale.y(it.high), scale.y(it.low)) } }, colors.steps)
        val points = (FIRST_HOUR * 60 until steps.until step 10) + steps.until
        if (steps.until > FIRST_HOUR * 60) {
            line(points.map { Offset(x(it), scale.y(steps.at(data.today, it) ?: 0.0)) }, colors.steps)
            end(Offset(x(steps.until), scale.y(now)), colors.steps)
        }
        for (hour in listOf(6, 12, 18)) write("%02d:00".format(hour), x(hour * 60), plot + 4.dp.toPx())
    }
}

/** The number of steps at the chosen time. */
fun Snapshot.stepReading(touch: Offset): String {
    val minute = FIRST_HOUR * 60 + (touch.x * (24 - FIRST_HOUR) * 60).toInt() / 10 * 10
    val time = "%02d:%02d".format(minute / 60 % 24, minute % 60)
    val steps = steps ?: return time
    return "$time · " + (if (minute > steps.until) "no value yet" else Measure.STEPS.text(steps.at(today, minute) ?: 0.0)) + (steps.usual(minute)?.let { ", usually ${Measure.STEPS.range(it)}" } ?: "")
}

/** A line above a chart that gives way to what is chosen on it. */
@Composable
fun Reading(touch: Touch, text: String?, otherwise: String, modifier: Modifier = Modifier) = Box(modifier.padding(bottom = 8.dp)) {
    // Keeps its height, or the chart would move under the finger.
    Soft(otherwise, if (text == null) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
    if (text != null) Chosen(text, touch)
}
