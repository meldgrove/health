package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Outcome
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.StageKind
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.closest
import io.github.meldgrove.health.core.listed
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.runs
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LANES = listOf(StageKind.AWAKE, StageKind.REM, StageKind.LIGHT, StageKind.DEEP)

/** The times and stages of a night, and what was measured during it. */
private val PARTS = Group.SLEEP.measures - Measure.SLEEP

/** One night, or sleep over a longer time. Both end on the same [day]. */
@Composable
fun SleepScreen(data: Snapshot, app: HealthApp, day: LocalDate, onDay: (LocalDate) -> Unit, sourceName: (String) -> String, onOpen: (Measure) -> Unit, onFinding: (Finding, Outcome) -> Unit, onInsights: () -> Unit, onBack: () -> Unit) = Screen {
    var period by rememberSaveable { mutableStateOf<Period?>(null) }
    PageTitle("Sleep", if (period == null) "Night to ${day.long(data.today)}" else data.today.format(LONG_DAY), onBack)
    Switch(listOf<Pair<Period?, String>>(null to "Night") + Period.entries.map { it to it.title }, period) { period = it }
    period?.let {
        History(data, app, Measure.SLEEP, it, day, { next -> period = next }, onDay) { if (it != Period.ALL) NightsCard(data, 28, end = day) }
        Along(app.insights, onFinding, onInsights)
        return@Screen
    }

    val first = data.nights.keys.minOrNull()
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconButton(Sign.BACK, "Night before", enabled = data.since != null || first != null && day > first) { onDay(day.minusDays(1)) }
        Label(if (day == data.today) "Last night" else day.long(data.today), 15, Modifier.weight(1f), FontWeight.SemiBold, align = TextAlign.Center)
        IconButton(Sign.NEXT, "Next night", enabled = day < data.today) { onDay(day.plusDays(1)) }
    }
    // What was usual before this night has to be there too, and what those values are worked out from.
    val there = data.since == null || data.reaches(day.minusDays(2 * Usual.DAYS)) && (day == data.today || data.begins(Measure.SLEEP, day))
    LaunchedEffect(there) { if (!there) app.readAll() }
    val night = data.nights[day]
    val check = remember(data, day) { DayCheck(data.values, day, sources = data.sources) }
    if (night == null) {
        DashedCard {
            Label("No sleep recorded for this night", 17, weight = FontWeight.SemiBold)
            check.last(Measure.SLEEP)?.let { (last, value) ->
                Soft("The night before with a value: ${last.text(data.today)}, ${Measure.SLEEP.text(value)}." + if (day == data.today) " If you wore your device, sync it with its app first." else "", Modifier.padding(top = 4.dp))
            }
        }
        NightsCard(data, 14, end = day)
    } else {
        NightCard(night, check)
        Parts(data.shown(PARTS), check, onOpen)
        PulseCard(night, app.store, data.order)
        Along(app.insights, onFinding, onInsights)
    }
    BackToToday(data, day, onDay)
    Row(Modifier.fillMaxWidth(), Arrangement.Center) { PinButton(Measure.SLEEP, app.tiles, app::arrange) }
    if (night != null) {
        Note("From ${sourceName(night.source)}.")
        DeleteButton("this night", "Night to ${day.long(data.today)}, ${clock(night.start, night.offsetAt(night.start))} to ${clock(night.end, night.offset)}. The heart rate stays.", Modifier.padding(horizontal = 4.dp)) {
            app.delete { delete(night.source, night.sessions) }
        }
    }
}

@Composable
private fun NightCard(night: Night, check: DayCheck) = Card {
    Value(Measure.SLEEP.text(night.asleep.toDouble()), size = 46)
    check.state(Measure.SLEEP)?.let {
        Label(Measure.SLEEP.word(it), 15, weight = FontWeight.SemiBold, color = palette.of(Measure.SLEEP, it))
        Soft("Usually ${Measure.SLEEP.range(check.usual(Measure.SLEEP)!!)}")
    }
    val whole = "${clock(night.start, night.offsetAt(night.start))} to ${clock(night.end, night.offset)}"
    if (!night.staged) {
        Soft("$whole, without sleep stages", Modifier.padding(top = 12.dp))
        return@Card
    }
    val touch = rememberTouch(night)
    val length = night.end - night.start
    Reading(
        touch, touch.value?.let { at ->
            val time = night.start + (at.x * length).toLong()
            "${clock(time, night.offsetAt(time))} · ${night.stages.find { time >= it.start && time < it.end }?.kind?.title ?: "no value"}"
        }, whole, Modifier.padding(top = 14.dp),
    )
    val lane = 30.dp
    // Larger names would cover each other, and the lanes need all four.
    SideBySideText {
        Chart("Sleep stages from $whole", lane * LANES.size, touch, right = 44.dp) {
            val tall = lane.toPx()
            LANES.forEachIndexed { i, it ->
                grid((i + 1) * tall)
                write(it.title, size.width, i * tall + tall / 2 - 7.dp.toPx(), Plot.Align.END)
            }
            var before: Offset? = null
            for (it in night.stages) {
                val row = LANES.indexOf(it.kind)
                if (row < 0) { before = null; continue }
                val from = (it.start - night.start).toFloat() / length * wide
                val to = (it.end - night.start).toFloat() / length * wide
                // Joined only where one stage follows the other without a gap.
                before?.let { last -> if (from - last.x < 1.dp.toPx()) drawLine(colors.soft.copy(alpha = .5f), Offset(from, last.y), Offset(from, (row + .5f) * tall), 1.dp.toPx()) }
                bar(from, row * tall + 5.dp.toPx(), maxOf(2.dp.toPx(), to - from), tall - 10.dp.toPx(), colors.of(it.kind), 4.dp)
                before = Offset(to, (row + .5f) * tall)
            }
            axis(hours(night, wide))
        }
    }
}

/** What differed of the [parts] of a night, and in one line what did not. */
@Composable
private fun Parts(parts: List<Measure>, check: DayCheck, onOpen: (Measure) -> Unit) {
    val differs = check.differs(parts)
    val same = check.same(parts)
    if (differs.isNotEmpty()) {
        Heading("What differed", Modifier.padding(start = 4.dp, top = 6.dp))
        Grid(differs.map { false }) {
            for (measure in differs) Card(onClick = { onOpen(measure) }) {
                val value = check.value(measure)!!
                Name(measure)
                Value(measure.text(value), Modifier.padding(top = 6.dp), 26)
                Label(measure.word(check.state(measure)!!), 14, weight = FontWeight.SemiBold, color = palette.of(measure, check.state(measure)))
                Meter(measure, value, check.usual(measure)!!, Modifier.padding(top = 8.dp, bottom = 2.dp))
                Soft("Usually ${measure.range(check.usual(measure)!!)}", size = 13)
            }
        }
    }
    val early = parts.filter { check.value(it) != null && check.usual(it) == null }
    if (early.isNotEmpty()) Card {
        Heading("Times and stages")
        Soft("What is usual shows after ${Usual.ENOUGH} nights with the same device")
        for (measure in early) {
            Hairline(Modifier.padding(top = 10.dp))
            Part(measure, check, onOpen)
        }
    }
    if (same.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    Card {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(palette.steps.copy(alpha = .14f)), Alignment.Center) { Icon(Sign.CHECK, palette.steps, 17.dp) }
            Label(if (same.size == parts.size) "Everything else is as usual" else listed(same.map { it.title }) + (if (same.size == 1) " is" else " are") + " as usual", 16, Modifier.weight(1f), FontWeight.SemiBold)
            Icon(if (open) Sign.UP else Sign.DOWN, size = 18.dp)
        }
        if (open) for (measure in same) {
            Hairline(Modifier.padding(top = 10.dp))
            Part(measure, check, onOpen)
        }
    }
}

@Composable
private fun Part(measure: Measure, check: DayCheck, onOpen: (Measure) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(measure) }.heightIn(min = 48.dp).padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val value = check.value(measure)!!
    Column(Modifier.weight(1f)) {
        Soft(measure.title)
        Value(measure.text(value), size = 19)
    }
    check.usual(measure)?.let {
        Column(Modifier.width(120.dp)) {
            Meter(measure, value, it)
            Soft(measure.range(it), Modifier.fillMaxWidth(), 13, TextAlign.Center)
        }
    }
}

/** The ends of the night, and full hours between them where there is room. */
private fun hours(night: Night, wide: Float): List<Pair<Float, String>> {
    val length = night.end - night.start
    val step = if (length > 5 * HOUR) 2 * HOUR else HOUR
    val shift = night.offset * 1000L
    val between = generateSequence((night.start + shift + step - 1) / step * step - shift) { it + step }.takeWhile { it < night.end }
        .filter { it - night.start > length / 6 && night.end - it > length / 6 }
    return (listOf(night.start) + between + night.end).map { (it - night.start).toFloat() / length * wide to clock(it, night.offsetAt(it)) }
}

@Composable
private fun PulseCard(night: Night, store: Store, order: Order) {
    val readings by produceState<List<Sample>?>(null, night, order) { value = withContext(Dispatchers.IO) { store.heartRate(night.start, night.end, order.of(Metric.HEART_RATE)) } }
    val all = readings ?: return
    Card {
        Heading("Heart rate asleep")
        if (all.isEmpty()) {
            Soft("No values for this night")
            return@Card
        }
        val runs = remember(all) { runs(all) }
        val low = remember(night, all) { night.lowest(all) }
        val lowest = low?.let { "lowest ${number(it.value)} bpm at ${clock(it.start, night.offsetAt(it.start))}" } ?: "no value while asleep"
        val touch = rememberTouch(all)
        val length = night.end - night.start
        fun x(time: Long) = (time - night.start).toFloat() / length
        Reading(
            touch, touch.value?.let { at ->
                val time = night.start + (at.x * length).toLong()
                "${clock(time, night.offsetAt(time))} · ${closest(runs, time)?.let { number(it.value) + " bpm" } ?: "no value"}"
            }, lowest.replaceFirstChar { it.uppercase() },
        )
        Chart("Heart rate during the night, $lowest", 80.dp, touch) {
            val scale = Scale(all.minOf { it.value } - 1, all.maxOf { it.value } + 1, plot, 4.dp.toPx())
            for (run in runs) line(run.map { Offset(x(it.start) * wide, scale.y(it.value)) }, colors.heart)
            low?.let { end(Offset(x(it.start) * wide, scale.y(it.value)), colors.heart) }
            axis(hours(night, wide))
        }
    }
}

/** Nights from falling asleep to waking, in front of the usual times for both. */
@Composable
fun NightsCard(data: Snapshot, count: Int, title: String = "Falling asleep and waking", end: LocalDate = data.today, top: @Composable () -> Unit = {}) = Card {
    val days = (count - 1L downTo 0).map(end::minusDays)
    val asleep = data.values.getValue(Measure.FELL_ASLEEP)
    val awake = data.values.getValue(Measure.WOKE_UP)
    val touch = rememberTouch(data, end)
    Heading(title)
    top()
    val chosen = touch.value?.let { days[(it.x * count).toInt().coerceAtMost(count - 1)] }
    Reading(
        touch, chosen?.let { day ->
            "${day.format(DAY_MONTH)} · " + (asleep[day]?.let { "${Measure.FELL_ASLEEP.text(it)} to ${Measure.WOKE_UP.text(awake.getValue(day))}" } ?: "no value")
        }, if (end == data.today) "Last $count nights. Bands: your usual times" else "$count nights to ${end.format(DAY_MONTH_YEAR)}. Bands: what was usual",
    )
    val shown = days.filter { it in asleep }
    val first = minOf(-HOUR.toDouble(), shown.minOfOrNull { asleep.getValue(it) } ?: 0.0) - HOUR / 4
    val bottom = maxOf(8.0 * HOUR, shown.maxOfOrNull { awake.getValue(it) } ?: 0.0) + HOUR / 4
    Chart("Falling asleep and waking in the $count nights to ${end.format(DAY_MONTH_YEAR)}", 150.dp, touch, right = 40.dp, line = false) {
        fun y(time: Double) = ((time - first) / (bottom - first) * plot).toFloat()
        for ((values, usual) in listOf(asleep, awake).map { it to Usual.of(it, end, sources = data.sources[Measure.SLEEP]) }) if (usual != null && values.isNotEmpty()) {
            bar(0f, y(usual.low), wide, maxOf(2.dp.toPx(), y(usual.high) - y(usual.low)), colors.sleep.copy(alpha = .15f))
        }
        for (hour in -12..20 step 4) if (hour * HOUR >= first && hour * HOUR <= bottom) grid(y(hour.toDouble() * HOUR), "%02d:00".format((hour + 24) % 24))
        val slot = wide / count
        val thick = minOf(12.dp.toPx(), slot - 2.dp.toPx())
        if (chosen != null) cursor((days.indexOf(chosen) + .5f) * slot)
        days.forEachIndexed { i, day ->
            val from = asleep[day]
            if (from == null) write("–", (i + .5f) * slot, y(3.0 * HOUR))
            else bar((i + .5f) * slot - thick / 2, y(from), thick, y(awake.getValue(day)) - y(from), colors.sleep.copy(alpha = if (day == (chosen ?: data.today)) 1f else .55f), 6.dp)
        }
        axis(listOf(0f to days.first().format(DAY_MONTH), wide to if (end == data.today) "today" else end.format(DAY_MONTH)))
    }
}

/** What clearly goes along with longer or shorter nights, and the way to all others. */
@Composable
private fun Along(insights: Insights?, onFinding: (Finding, Outcome) -> Unit, onInsights: () -> Unit) = Card {
    Heading("Goes along with")
    val found = insights?.clear.orEmpty().filter { it[Outcome.SLEEP]?.clear == true }
    for (it in found) FindingLine(it, it[Outcome.SLEEP]!!) { onFinding(it, Outcome.SLEEP) }
    if (insights != null && found.isEmpty()) Soft("Nothing clear so far.", Modifier.padding(top = 4.dp))
    Link("More insights", onInsights)
}
