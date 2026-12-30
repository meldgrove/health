package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.runs
import io.github.meldgrove.health.core.time
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WEEKDAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

@Composable
fun ActivitiesScreen(data: Snapshot, zones: Zones, sourceName: (String) -> String, onDelete: (Activity) -> Unit) = Screen {
    Title("Activities")
    if (data.activities.isEmpty()) {
        Card {
            Label("No activities yet", 18, color = palette.soft)
            Soft("Activities appear here when an app writes them to Health Connect.", Modifier.padding(top = 4.dp))
        }
        return@Screen
    }
    var open by remember(data) { mutableStateOf(data.activities.first()) }
    Detail(open, zones, data.today, sourceName(open.source)) { onDelete(open) }
    val others = data.activities.filter { it !== open }
    if (others.isNotEmpty()) Card {
        others.forEachIndexed { i, it ->
            if (i > 0) Hairline()
            Item(it, zones, data.today) { open = it }
        }
    }
    if (data.moreActivities) Note("The newest ${data.activities.size} activities.")
}

private fun date(session: Session, today: LocalDate): String {
    val day = dayOf(session.start, session.offset)
    return (if (day == today) "Today" else day.format(WEEKDAY)) + ", " + clock(session.start, session.offset)
}

@Composable
private fun Detail(activity: Activity, zones: Zones, today: LocalDate, source: String, onDelete: () -> Unit) = Card {
    val session = activity.session
    val readings = activity.heartRate
    Head(session.title, date(session, today))
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Fact(time(session.end - session.start), "Time", Modifier.weight(1f))
        Fact(if (readings.isEmpty()) "none" else number(readings.map { it.value }.average()) + " bpm", "Average heart rate", Modifier.weight(1f))
    }
    if (readings.isEmpty()) Soft("No heart rate for this activity.") else Pulse(activity, zones)
    Soft("From $source.", Modifier.padding(top = 8.dp), 13)
    DeleteButton("this activity", "${session.title}, ${date(session, today)}, ${time(session.end - session.start)}. The heart rate stays.", onDelete = onDelete)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pulse(activity: Activity, zones: Zones) {
    val session = activity.session
    val readings = activity.heartRate
    val runs = remember(activity) { runs(readings) }
    val high = readings.maxOf { it.value }
    val length = session.end - session.start
    var touched by remember(activity) { mutableStateOf<Float?>(null) }
    val text = touched?.let { at ->
        "${time((at * length).toLong())} · ${closest(runs, session.start + (at * length).toLong())?.let { number(it.value) + " bpm" } ?: "no value"}"
    } ?: "highest ${number(high)} bpm"
    Head("Heart rate", text, Modifier.padding(bottom = 4.dp))
    Chart("Heart rate during the activity, highest ${number(high)} bpm", 96.dp, { touched = it }, right = 32.dp) {
        val low = readings.minOf { it.value }
        val scale = Scale(low - 5, high + 5, plot, 0f)
        for (bpm in 40..220 step if (high - low > 60) 30 else 20) if (bpm > low && bpm < high) grid(scale.y(bpm.toDouble()), "$bpm")
        for (run in runs) line(run.map { Offset((it.start - session.start).toFloat() / length * wide, scale.y(it.value)) }, colors.heart)
        axis(listOf(0f to "0 min", wide / 2 to time(length / 2), wide to time(length)))
    }
    val times = zones.times(readings, session.end)
    ZoneBar(times)
    FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(4.dp)) {
        times.forEachIndexed { i, it ->
            if (it > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(ZoneColors[i], square = true)
                Soft("Zone ${i + 1}: ${time(it)}", size = 13)
            }
        }
    }
}

@Composable
private fun Fact(value: String, name: String, modifier: Modifier) = Column(modifier) {
    Value(value, size = 20)
    Soft(name)
}

@Composable
private fun Item(activity: Activity, zones: Zones, today: LocalDate, onOpen: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Show details", onClick = onOpen).padding(vertical = 12.dp),
) {
    Head(activity.session.title, date(activity.session, today))
    Row(Modifier.fillMaxWidth()) {
        Soft(time(activity.session.end - activity.session.start), Modifier.weight(1f), 16)
        if (activity.heartRate.isEmpty()) Soft("No heart rate", size = 16, align = TextAlign.End)
        else Label(number(activity.heartRate.map { it.value }.average()) + " bpm", 16)
    }
    if (activity.heartRate.isNotEmpty()) ZoneBar(zones.times(activity.heartRate, activity.session.end))
}

@Composable
private fun ZoneBar(times: List<Long>) = Row(
    Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clearAndSetSemantics {
        contentDescription = times.withIndex().filter { it.value > 0 }.joinToString { "zone ${it.index + 1}: ${time(it.value)}" }
    },
    Arrangement.spacedBy(2.dp),
) {
    times.forEachIndexed { i, it -> if (it > 0) Box(Modifier.weight(it.toFloat()).height(8.dp).clip(RoundedCornerShape(3.dp)).background(ZoneColors[i])) }
}
