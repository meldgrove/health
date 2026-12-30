package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.StageKind
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.runs
import io.github.meldgrove.health.core.time
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LANES = listOf(StageKind.AWAKE, StageKind.REM, StageKind.LIGHT, StageKind.DEEP)

@Composable
fun SleepScreen(data: Snapshot, store: Store, sourceName: (String) -> String, onDelete: (Night) -> Unit) = Screen {
    var day by remember(data.today) { mutableStateOf(data.today) }
    val first = data.nights.keys.minOrNull()
    Title("Sleep", "Night to ${day.format(LONG_DAY)}") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RoundButton("‹", "Night before", first != null && day > first) { day = day.minusDays(1) }
            RoundButton("›", "Next night", day < data.today) { day = day.plusDays(1) }
        }
    }
    val night = data.nights[day]
    if (night == null) Card {
        Label("No sleep recorded for this night", 18, color = palette.soft)
        data.nights.keys.maxOrNull()?.let { last ->
            if (day == data.today) Soft("The newest night is ${last.format(DAY_MONTH)}. If you wore your device, sync it with its app first.", Modifier.padding(top = 4.dp))
        }
    } else {
        NightCard(data, night, day)
        PulseCard(night, store)
    }
    if (data.nights.isNotEmpty()) NightsCard(data)
    if (night != null) {
        Note("From ${sourceName(night.source)}.")
        DeleteButton("this night", "Night to ${day.format(LONG_DAY)}, ${clock(night.start, night.offset)} to ${clock(night.end, night.offset)}. The heart rate stays.", Modifier.padding(horizontal = 4.dp)) { onDelete(night) }
    }
}

@Composable
private fun NightCard(data: Snapshot, night: Night, day: LocalDate) = Card {
    Value(time(night.asleep), size = 48)
    remember(data, day) { Usual.of(data.values.getValue(Measure.SLEEP), day) }?.let { Soft("Usually ${time(it.low.toLong())} to ${time(it.high.toLong())}") }
    val whole = "${clock(night.start, night.offset)} to ${clock(night.end, night.offset)}"
    if (night.stages.none { it.kind in LANES }) {
        Label("$whole, without sleep stages", 16, Modifier.padding(top = 12.dp))
        return@Card
    }
    var touched by remember(night) { mutableStateOf<Float?>(null) }
    val length = night.end - night.start
    val text = touched?.let { at ->
        val time = night.start + (at * length).toLong()
        "${clock(time, night.offset)} · ${night.stages.find { time >= it.start && time < it.end }?.kind?.title ?: "no value"}"
    } ?: whole
    Head("Stages", text, Modifier.padding(top = 16.dp, bottom = 4.dp))
    val lane = 26.dp
    Chart("Sleep stages from $whole", lane * LANES.size, { touched = it }) {
        val tall = lane.toPx()
        LANES.indices.forEach { grid((it + 1) * tall) }
        for (it in night.stages) {
            val row = LANES.indexOf(it.kind)
            if (row < 0) continue
            val from = (it.start - night.start).toFloat() / length * wide
            val width = maxOf(2.dp.toPx(), it.length.toFloat() / length * wide - 2.dp.toPx())
            bar(minOf(from + 1.dp.toPx(), wide - width), row * tall + 4.dp.toPx(), width, tall - 8.dp.toPx(), colors.of(it.kind))
        }
        axis(hours(night, wide))
    }
    val usual = remember(data, day) {
        LANES.associateWith { kind -> Usual.of(data.nights.filterValues { it.stages.isNotEmpty() }.mapValues { it.value.total(kind).toDouble() }, day) }
    }
    for (kind in LANES) Row(Modifier.fillMaxWidth().padding(top = 6.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Dot(palette.of(kind), square = true)
        Label(kind.title, 15, Modifier.weight(1f))
        Label(time(night.total(kind)), 15, weight = FontWeight.SemiBold)
        Soft(usual[kind]?.let(Measure.SLEEP::range) ?: "", Modifier.width(92.dp), 13, TextAlign.End)
    }
}

/** The ends of the night, and full hours between them where there is room. */
private fun hours(night: Night, wide: Float): List<Pair<Float, String>> {
    val length = night.end - night.start
    val step = if (length > 5 * HOUR) 2 * HOUR else HOUR
    val shift = night.offset * 1000L
    val between = generateSequence((night.start + shift + step - 1) / step * step - shift) { it + step }.takeWhile { it < night.end }
        .filter { it - night.start > length / 6 && night.end - it > length / 6 }
    return (listOf(night.start) + between + night.end).map { (it - night.start).toFloat() / length * wide to clock(it, night.offset) }
}

@Composable
private fun PulseCard(night: Night, store: Store) {
    val readings by produceState<List<Sample>?>(null, night) { value = withContext(Dispatchers.IO) { store.heartRate(night.start, night.end) } }
    val all = readings ?: return
    Card {
        if (all.isEmpty()) {
            Head("Heart rate asleep", "")
            Label("No values for this night", 18, color = palette.soft)
            return@Card
        }
        val runs = remember(all) { runs(all) }
        val low = all.minOf { it.value }
        var touched by remember(all) { mutableStateOf<Float?>(null) }
        val length = night.end - night.start
        val text = touched?.let { at ->
            val time = night.start + (at * length).toLong()
            "${clock(time, night.offset)} · ${closest(runs, time)?.let { number(it.value) + " bpm" } ?: "no value"}"
        } ?: "lowest ${number(low)} bpm"
        Head("Heart rate asleep", text, Modifier.padding(bottom = 4.dp))
        Chart("Heart rate during the night, lowest ${number(low)} bpm", 54.dp, { touched = it }) {
            val scale = Scale(low - 1, all.maxOf { it.value } + 1, plot, 2.dp.toPx())
            for (run in runs) line(run.map { Offset((it.start - night.start).toFloat() / length * wide, scale.y(it.value)) }, colors.heart)
            axis(hours(night, wide))
        }
    }
}

@Composable
private fun NightsCard(data: Snapshot) = Card {
    val days = (13L downTo 0).map(data.today::minusDays)
    var touched by remember(data) { mutableStateOf<LocalDate?>(null) }
    val text = touched?.let { day ->
        "${day.format(DAY_MONTH)} · " + (data.nights[day]?.let { "${clock(it.start, it.offset)} to ${clock(it.end, it.offset)}" } ?: "no value")
    } ?: "falling asleep to waking"
    Head("Last 14 nights", text, Modifier.padding(bottom = 8.dp))
    // Hours from midnight of the day the night ends; the evening before is negative.
    fun hour(time: Long, day: LocalDate, offset: Int) = (time / 1000 + offset - day.toEpochDay() * 86_400) / 3600f
    val shown = days.mapNotNull { day -> data.nights[day]?.let { day to it } }
    val top = minOf(-1f, shown.minOfOrNull { (day, it) -> hour(it.start, day, it.offset) } ?: -1f)
    val bottom = maxOf(8f, shown.maxOfOrNull { (day, it) -> hour(it.end, day, it.offset) } ?: 8f)
    Chart("Sleep times of the last 14 nights", 120.dp, { at -> touched = at?.let { days[(it * 14).toInt().coerceAtMost(13)] } }, right = 40.dp) {
        fun y(hour: Float) = (hour - top) / (bottom - top) * plot
        for (hour in -8..16 step 4) if (hour >= top && hour <= bottom) grid(y(hour.toFloat()), "%02d:00".format((hour + 24) % 24))
        val slot = wide / 14
        days.forEachIndexed { i, day ->
            val night = data.nights[day]
            if (night == null) write("–", (i + .5f) * slot, y(3f))
            else {
                val from = y(hour(night.start, day, night.offset))
                bar((i + .5f) * slot - 6.dp.toPx(), from, 12.dp.toPx(), y(hour(night.end, day, night.offset)) - from, colors.sleep.copy(alpha = if (day == data.today) 1f else .55f), 4.dp)
            }
        }
        axis(listOf(0f to days.first().format(DAY_MONTH), wide to "today"))
    }
}
