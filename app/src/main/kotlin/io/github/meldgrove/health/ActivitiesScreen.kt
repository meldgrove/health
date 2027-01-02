package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.REST
import io.github.meldgrove.health.core.average
import io.github.meldgrove.health.core.Combined
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.listed
import io.github.meldgrove.health.core.shortText
import io.github.meldgrove.health.core.sourceText
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.originText
import io.github.meldgrove.health.core.runs
import io.github.meldgrove.health.core.time
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** So many activities are shown at first, and more with each tap. */
private const val MORE = 20

private val WEEKDAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

@Composable
fun ActivitiesPage(data: Snapshot, app: HealthApp, appName: (String) -> String) {
    if (data.workouts.isEmpty()) {
        Card {
            Label("No activities yet", 18, color = palette.soft)
            Soft("Activities appear here when an app writes them to Health Connect.", Modifier.padding(top = 4.dp))
        }
        return
    }
    val years = remember(data) { data.workouts.groupBy { all -> all.first().second.let { dayOf(it.start, it.offset) }.year }.toList().sortedByDescending { it.first }.toMap() }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    var count by rememberSaveable { mutableIntStateOf(MORE) }
    val year = picked.takeIf { it in years } ?: years.keys.first()
    val own = years.getValue(year)
    if (years.size > 1) FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for (it in years.keys) Box(Modifier.clip(CircleShape).selectable(it == year, role = Role.Tab) { picked = it; count = MORE }) { Chip("$it", it == year) }
    }
    // The newest ones are there already. Of the others the heart rate is read first.
    val newest = remember(data, year) { data.activities.filter { dayOf(it.session.start, it.session.offset).year == year } }
    val read by produceState<Pair<Int, List<Activity>>?>(null, data, year, count) {
        // What was read before can hold an activity that is deleted by now.
        value = if (newest.size < minOf(count, own.size)) withContext(Dispatchers.IO) { year to app.snapshots.activities(own.take(count)) } else null
    }
    val all = read?.takeIf { it.first == year && it.second.size > newest.size }?.second ?: newest.take(count)
    if (all.isEmpty()) {
        Card { Soft("Reading …") }
        return
    }
    // Which recording is shown. Not the activity itself: it is another object after each reading and after a change.
    var chosen by remember { mutableStateOf<Triple<String, Long, Long>?>(null) }
    fun Activity.key() = Triple(source, session.start, session.end)
    val open = all.find { it.recordings.any { one -> one.key() == chosen } } ?: all.first()
    val shown = open.recordings.find { it.key() == chosen } ?: open
    Detail(open, shown, app.store, app.zones, data.today, appName, { chosen = it.key() }, { app.choose(open, it) }) {
        // What is left of the workout stays on the page.
        chosen = open.recordings.find { it !== shown }?.key()
        app.delete(open, shown)
    }
    val others = all.filter { it !== open }
    if (others.isNotEmpty()) Card {
        others.forEachIndexed { i, it ->
            if (i > 0) Hairline()
            Item(it, app.zones, data.today) { chosen = it.key() }
        }
        if (own.size > all.size) Button("Show more", Modifier.padding(top = 8.dp)) { count = all.size + MORE }
    }
    Note(if (own.size > all.size) "${all.size} of ${own.size} activities in $year." else if (own.size == 1) "1 activity in $year." else "${own.size} activities in $year.")
}

fun day(session: Session, today: LocalDate): String = dayOf(session.start, session.offset).let { if (it == today) "Today" else it.format(WEEKDAY) }

private fun date(session: Session, today: LocalDate): String = day(session, today) + ", " + clock(session.start, session.offset)

@Composable
private fun Detail(
    workout: Activity, activity: Activity, store: Store, zones: Zones, today: LocalDate, appName: (String) -> String, onShow: (Activity) -> Unit, onChoose: (Sport?) -> Unit, onDelete: () -> Unit,
) = Card {
    val session = activity.session
    val readings = activity.heartRate
    val found by produceState<Combined?>(null, activity) { value = withContext(Dispatchers.IO) { store.workout(activity.recordings.map { it.source to it.session }, activity.chosen) } }
    // Until the new one is read, this is still the activity shown before.
    val measured = found?.takeIf { it.lead.source == activity.source && it.session == session }
    val touch = rememberTouch(activity)
    Head(activity.name, date(session, today))
    if (workout.others.isNotEmpty()) Recordings(workout, activity, appName, onShow)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Fact(time(session.end - session.start), "Time", Modifier.weight(1f))
        Fact(average(readings, session.end)?.let { number(it) + " bpm" } ?: "none", "Average heart rate", Modifier.weight(1f))
    }
    for (pair in measured?.facts.orEmpty().chunked(2)) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        for (it in pair) Fact(it.value, it.name, Modifier.weight(1f))
        if (pair.size == 1) Spacer(Modifier.weight(1f))
    }
    if (measured?.speedFromDistance == true) Soft(
        "Average ${measured.sport.speedTitle}: " + (measured.distanceTime?.let { "only over the ${time(it)} for which the distance was measured." }
            ?: "distance divided by ${measured.speedTime?.let { "the ${time(it)} of its recording" } ?: "time"}, breaks included."),
        Modifier.padding(bottom = 10.dp), 13,
    )
    if (readings.isEmpty()) Soft("No heart rate for this activity.") else Pulse(activity, zones, touch)
    if (measured != null) {
        val speed = measured.readings(Metric.SPEED)
        val power = measured.readings(Metric.POWER)
        val name = measured.sport.speedTitle.replaceFirstChar(Char::uppercase)
        if (speed.size > 1) Curve(name, session, speed, palette.steps, touch, Modifier.padding(top = 16.dp), top = "fastest", shortestGap = REST, format = measured.sport::speed)
        if (power.size > 1) Curve("Power", session, power, palette.steps, touch, Modifier.padding(top = 16.dp), shortestGap = REST) { number(it) + " W" }
    }
    if (measured != null) Soft(
        originText(measured, activity.heartRateSource, appName) + if (activity.chosen == null) "" else " Recorded as “${session.title}”. You chose the type.",
        Modifier.padding(top = 8.dp), 13,
    )
    // For the whole workout, so not where a single recording is shown: the first one may know the type.
    if (activity === workout) {
        val choices = measured?.let { Sport.choices(it.lead.own) }.orEmpty()
        if (activity.chosen != null || choices.isNotEmpty()) SportButton(activity, choices, onChoose)
    }
    if (workout.others.isEmpty()) DeleteButton("this activity", "${activity.name}, ${date(session, today)}, ${time(session.end - session.start)}. The heart rate stays.", onDelete = onDelete)
    else DeleteButton(
        "this recording", "${activity.name} from ${sourceText(activity.source, appName = appName)}, ${date(session, today)}, ${time(session.end - session.start)}. " +
            "The heart rate stays, and so does what ${listed(workout.recordings.filter { it !== activity }.map { sourceText(it.source, activity.source, appName) })} recorded.",
        onDelete = onDelete,
    )
}

/** The first one is filled up from the others, and each of these shows only what it recorded itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Recordings(workout: Activity, shown: Activity, appName: (String) -> String, onShow: (Activity) -> Unit) {
    val all = workout.recordings
    val names = all.map { shortText(it.source, appName) }
    Soft("Recorded by ${all.size} sources", Modifier.padding(top = 6.dp), 13)
    FlowRow(Modifier.padding(top = 8.dp).selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        all.forEachIndexed { i, it ->
            val name = if (names.count { it == names[i] } > 1) sourceText(it.source, appName = appName) else names[i]
            Box(Modifier.clip(CircleShape).selectable(it === shown, role = Role.RadioButton) { onShow(it) }) { Chip(name, it === shown) }
        }
    }
}

/** For what the source does not know: the type at all, or which kind of strength training. */
@Composable
private fun SportButton(activity: Activity, choices: List<Sport>, onChoose: (Sport?) -> Unit) {
    var asking by remember(activity.source, activity.session.start) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { asking = true }, Alignment.CenterStart) {
        Label("Change type", 15, weight = FontWeight.Medium)
    }
    if (asking) Question("What kind of activity was it?", { asking = false }) {
        fun choose(sport: Sport?) { asking = false; onChoose(sport) }
        // First, because the list can be long.
        if (activity.chosen != null) QuietButton("Back to “${activity.session.title}”") { choose(null) }
        Column(Modifier.selectableGroup()) {
            choices.forEachIndexed { i, it ->
                val on = it == activity.chosen
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { choose(it) }, verticalAlignment = Alignment.CenterVertically) {
                    Label(it.title, 16, Modifier.weight(1f), if (on) FontWeight.SemiBold else FontWeight.Normal)
                    if (on) Label("Chosen", 14)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pulse(activity: Activity, zones: Zones, touch: Touch) {
    val readings = activity.heartRate
    val low = readings.minOf { it.value }
    val high = readings.maxOf { it.value }
    val lines = (40..220 step if (high - low > 60) 30 else 20).filter { it > low && it < high }
    Curve("Heart rate", activity.session, readings, palette.heart, touch, lines = lines) { number(it) + " bpm" }
    val times = remember(activity, zones) { zones.times(readings, activity.session.end) }
    ZoneBar(times, activity.session)
    FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(4.dp)) {
        times.forEachIndexed { i, it ->
            if (it > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(palette.zones[i], square = true)
                Soft("Zone ${i + 1}: ${time(it)}", size = 13)
            }
        }
        val missing = Zones.missing(times, activity.session.end - activity.session.start)
        if (missing > 0) Soft("Not measured: ${time(missing)}", size = 13)
    }
}

/**
 * Readings during the activity, all on the same time axis and read together. [lines] are drawn
 * across with their number. Pace and power have a short gap, because they stop in every rest.
 */
@Composable
private fun Curve(
    name: String, session: Session, readings: List<Sample>, color: Color, touch: Touch, modifier: Modifier = Modifier, lines: List<Int> = emptyList(), top: String = "highest",
    shortestGap: Long = 2 * MINUTE, format: (Double) -> String,
) = Column(modifier) {
    val runs = remember(readings) { runs(readings, shortestGap) }
    val low = readings.minOf { it.value }
    val high = readings.maxOf { it.value }
    val length = session.end - session.start
    val highest = "$top ${format(high)}"
    val text = touch.value?.let { at ->
        val time = (at.x * length).toLong()
        "${time(time)} · ${closest(runs, session.start + time, shortestGap / 4)?.let { format(it.value) } ?: "no value"}"
    } ?: highest
    Head(name, text, Modifier.padding(bottom = 4.dp), touch)
    Chart("$name during the activity, $highest", 96.dp, touch, right = 32.dp) {
        val air = maxOf((high - low) * .1, if (high == low) 1.0 else 0.0)
        val scale = Scale(low - air, high + air, plot, 0f)
        for (it in lines) grid(scale.y(it.toDouble()), "$it")
        for (run in runs) line(run.map { Offset((it.start - session.start).toFloat() / length * wide, scale.y(it.value)) }, color)
        axis(listOf(0f to "0 min", wide / 2 to time(length / 2), wide to time(length)))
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
    Head(activity.name, date(activity.session, today))
    Row(Modifier.fillMaxWidth()) {
        Soft(time(activity.session.end - activity.session.start), Modifier.weight(1f), 16)
        val average = remember(activity) { average(activity.heartRate, activity.session.end) }
        if (average == null) Soft("No heart rate", size = 16, align = TextAlign.End) else Label(number(average) + " bpm", 16)
    }
    if (activity.heartRate.isNotEmpty()) ZoneBar(remember(activity, zones) { zones.times(activity.heartRate, activity.session.end) }, activity.session)
}

@Composable
fun ZoneBar(times: List<Long>, session: Session) = Row(
    Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clearAndSetSemantics {
        val missing = Zones.missing(times, session.end - session.start)
        contentDescription = (times.withIndex().filter { it.value > 0 }.map { "zone ${it.index + 1}: ${time(it.value)}" } + listOfNotNull("not measured: ${time(missing)}".takeIf { missing > 0 })).joinToString()
    },
    Arrangement.spacedBy(2.dp),
) {
    times.forEachIndexed { i, it -> if (it > 0) Box(Modifier.weight(it.toFloat()).height(8.dp).clip(RoundedCornerShape(3.dp)).background(palette.zones[i])) }
    val missing = Zones.missing(times, session.end - session.start)
    if (missing > 0) Box(Modifier.weight(missing.toFloat()).height(8.dp).clip(RoundedCornerShape(3.dp)).background(palette.hair))
}
