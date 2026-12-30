package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.runs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
val LONG_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)

/** The clock at a time, by default where the phone is now. */
fun clock(time: Long, offset: Int? = null): String = CLOCK.format(
    Instant.ofEpochMilli(time).atZone(offset?.let(java.time.ZoneOffset::ofTotalSeconds) ?: ZoneId.systemDefault()),
)

@Composable
fun TodayScreen(data: Snapshot, notice: String?, onSources: () -> Unit) = Screen {
    Title("Today", data.today.format(LONG_DAY)) { TextButton("Sources", onSources) }
    if (notice != null) Card {
        Label(notice, 16)
        Button(if (data.empty) "Choose sources" else "Open sources", Modifier.padding(top = 12.dp), onClick = onSources)
    }
    if (data.empty) return@Screen
    DayCard(data)
    Card { Rows(data, listOf(Measure.SLEEP, Measure.HRV, Measure.HRV_SDNN, Measure.RESTING, Measure.BREATHING, Measure.OXYGEN, Measure.SKIN)) }
    Card { Rows(data, listOf(Measure.STEPS, Measure.MINDFULNESS)) }
    Card {
        Rows(data, listOf(Measure.WEIGHT, Measure.BODY_FAT, Measure.MUSCLE))
        data.bloodPressure.firstOrNull()?.let {
            Hairline()
            PressureRow(it, data.today)
        }
    }
    Note("Dot: today. Darker bar: your usual range over the last 60 days.")
}

@Composable
private fun DayCard(data: Snapshot) = Card {
    val runs = remember(data) { runs(data.heartRate) }
    val until = remember(data) { data.today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    val length = until - data.chartFrom
    var touched by remember(data) { mutableStateOf<Float?>(null) }
    val now = remember(data) { System.currentTimeMillis() }
    val text = touched?.let { at ->
        val time = data.chartFrom + (at * length).toLong()
        "${clock(time)} · " + if (time > now) "later today" else closest(runs, time)?.let { number(it.value) + " bpm" } ?: "no value"
    } ?: "since ${clock(data.chartFrom)}, bpm"
    Head("Heart rate", text, Modifier.padding(bottom = 16.dp))
    val night = data.nights[data.today]
    val activities = data.activities.filter { it.session.end > data.chartFrom }
    val newest = data.heartRate.lastOrNull()
    Chart(
        "Heart rate since ${clock(data.chartFrom)}. " + if (newest == null) "No values." else "Last value ${number(newest.value)} at ${clock(newest.start)}.",
        112.dp, { touched = it }, axis = 40.dp,
    ) {
        fun x(time: Long) = (time - data.chartFrom).toFloat() / length * wide
        val high = maxOf(160.0, (data.heartRate.maxOfOrNull { it.value } ?: 0.0) + 5)
        val low = minOf(40.0, (data.heartRate.minOfOrNull { it.value } ?: 60.0) - 5)
        val scale = Scale(low, high, plot, 0f)
        listOf(50.0, 100.0, 150.0).forEach { grid(scale.y(it), number(it)) }
        for (run in runs) line(run.map { Offset(x(it.start), scale.y(it.value)) }, colors.heart)
        if (runs.isEmpty()) write("No heart rate yet", wide / 2, plot / 2)
        val strip = plot + 6.dp.toPx()
        val tall = 10.dp.toPx()
        if (night != null) {
            if (night.stages.isEmpty()) drawRect(colors.sleep, Offset(x(night.start), strip), Size(x(night.end) - x(night.start), tall))
            for (it in night.stages) drawRect(colors.of(it.kind), Offset(x(it.start), strip), Size(x(it.end) - x(it.start), tall))
            write("Asleep ${clock(night.start, night.offset)} to ${clock(night.end, night.offset)}", x((night.start + night.end) / 2), strip + tall + 2.dp.toPx())
        }
        for (it in activities) bar(x(it.session.start), strip, maxOf(4.dp.toPx(), x(it.session.end) - x(it.session.start)), tall, colors.heart, 2.dp)
        activities.firstOrNull()?.session?.let { if (night == null || it.start > night.end + 4 * HOUR) write(it.title, x((it.start + it.end) / 2), strip + tall + 2.dp.toPx()) }
        drawLine(colors.hair, Offset(x(now), 0f), Offset(x(now), strip + tall), 1.5.dp.toPx())
    }
}

@Composable
private fun Rows(data: Snapshot, measures: List<Measure>) = data.shown(measures).forEachIndexed { i, measure ->
    if (i > 0) Hairline()
    val values = data.values.getValue(measure)
    val value = values[data.today]
    val after = when {
        measure.adds -> " so far"
        measure == Measure.SKIN -> " vs. usual"
        else -> ""
    }
    ValueRow(measure.title, palette.of(measure), value?.let(measure::text), after) {
        val usual = remember(data) { Usual.of(values, data.today) }
        when {
            value == null -> values.keys.maxOrNull().let { last ->
                val none = if (measure == Measure.SKIN) "After a week of nights" else "none so far"
                Soft(if (last == null) none else "${last.format(DAY_MONTH)}\n${measure.text(values.getValue(last))}", size = 13, align = TextAlign.Center)
            }
            usual != null -> {
                Meter(measure, value, usual)
                Soft(measure.range(usual), size = 13, align = TextAlign.Center)
            }
            else -> Soft("Usual range after a week", size = 13, align = TextAlign.Center)
        }
    }
}

/** The newest reading. Two values have no single usual range, so it shows when that was instead. */
@Composable
private fun PressureRow(newest: BloodPressure, today: LocalDate) {
    val text = BloodPressure.text(newest.upper, newest.lower)
    val now = newest.day == today
    ValueRow("Blood pressure", palette.heart, text.takeIf { now }) {
        Soft(if (now) "at ${clock(newest.time, newest.offset)}" else "${newest.day.format(DAY_MONTH)}\n$text", size = 13, align = TextAlign.Center)
    }
}

/** A name with its value of today on the left, and what helps to read it on the right. */
@Composable
private fun ValueRow(title: String, color: Color, value: String?, after: String = "", right: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(color)
            Soft(title)
        }
        if (value != null) Value(value, after = after) else Label("No value today", 18, color = palette.soft)
    }
    Column(Modifier.width(116.dp), horizontalAlignment = Alignment.CenterHorizontally) { right() }
}

/** The usual range as a bar, and today's value as a dot on it. */
@Composable
private fun Meter(measure: Measure, value: Double, usual: Usual) {
    val colors = palette
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        val edge = 6.dp.toPx()
        val middle = size.height / 2
        val span = (usual.max - usual.min).takeIf { it > 0 } ?: 1.0
        fun x(v: Double) = edge + (size.width - 2 * edge) * ((v - usual.min) / span).coerceIn(0.0, 1.0).toFloat()
        fun bar(from: Float, to: Float, height: Float, color: Color) =
            drawRoundRect(color, Offset(from, middle - height / 2), Size(to - from, height), CornerRadius(height / 2))
        bar(0f, size.width, 4.dp.toPx(), colors.hair)
        bar(x(usual.low) - edge / 2, x(usual.high) + edge / 2, 8.dp.toPx(), colors.soft.copy(alpha = .45f))
        drawCircle(colors.card, 8.dp.toPx(), Offset(x(value), middle))
        drawCircle(colors.of(measure), 6.dp.toPx(), Offset(x(value), middle))
    }
}
