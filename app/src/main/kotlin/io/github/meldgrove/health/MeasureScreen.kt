package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Side
import io.github.meldgrove.health.core.Site
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.YearOfValues
import io.github.meldgrove.health.core.listed
import io.github.meldgrove.health.core.usualByTime
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** So many days the table shows at first, and more with each tap. */
private const val MORE = 10

/** One value: today, over time, and what else belongs to it. */
@Composable
fun MeasureScreen(
    measure: Measure, data: Snapshot, app: HealthApp, period: Period, end: LocalDate, sourceName: (String) -> String, appName: (String) -> String,
    onPeriod: (Period) -> Unit, onEnd: (LocalDate) -> Unit, onSwitch: (Measure) -> Unit, onType: (LocalDate, Measure?) -> Unit, onBack: () -> Unit,
) = Screen {
    PageTitle(measure.title, data.today.format(LONG_DAY), onBack)
    Siblings(measure, data.shown(measure.group.measures), onSwitch)
    when (measure) {
        Measure.HEART_RATE -> PulseToday(data, app)
        Measure.ACTIVITIES -> {
            Row { PinButton(measure, app.tiles, app::arrange) }
            ActivitiesPage(data, app, appName)
            return@Screen
        }
        Measure.BLOOD_PRESSURE -> {
            PressureToday(data, app)
            PeriodBar(period, onPeriod)
            Stretch(data, period, end, data.first(measure), data.since != null, onEnd)
            Older(data, app, measure, period, end) {
                PressureTrend(data, period, end)
                if (period == Period.ALL) YearsCard(data, measure) { onPeriod(Period.YEAR); onEnd(it) }
            }
            BackToToday(data, if (period == Period.ALL) data.today else end, onEnd)
            Readings(data, app, sourceName) { app.delete { delete(it) } }
            return@Screen
        }
        else -> ValueToday(measure, data, app) { onType(data.today, measure) }
    }
    explanation(measure)?.let { Note(it) }
    if (measure.fromTape) data.needs(measure)?.let { Note("$it.") }
    hand(measure, data, app.profile.hand)?.let { Note(it) }
    if (measure == Measure.STEPS && data.steps != null) Card {
        val touch = rememberTouch(data)
        Heading("Through the day")
        Reading(touch, touch.value?.let(data::stepReading), "Band: what is usual at each time")
        StepsChart(data, 130.dp, touch)
    }
    PeriodBar(period, onPeriod)
    History(data, app, measure, period, end, onPeriod, onEnd)
    if (measure.group == Group.BODY) Measurements(measure, data, app, sourceName, { onType(it, null) }) { app.delete { delete(it) } }
    val from = remember(data, measure, period, end) {
        val days = data.days.getValue(measure)
        if (period == Period.ALL) days.values.sortedByDescending { it.day }.map { it.source }.distinct() else listOfNotNull(data.newest(measure, end)?.let { days.getValue(it).source })
    }
    if (!measure.fromTape && from.isNotEmpty()) Note("From ${listed(from.map(sourceName))}.")
}

/** What the name alone does not tell. */
private fun explanation(measure: Measure): String? = when (measure) {
    Measure.HRV_SDNN -> "Calculated in another way than RMSSD. The two can't be compared."
    Measure.BREATHING, Measure.OXYGEN -> "The average during sleep."
    Measure.SKIN -> "Calculated: the average during sleep minus what was usual in the 60 nights before."
    Measure.VO2_MAX -> "Most devices estimate it from pulse and pace."
    Measure.NARROW_WAIST -> "Only for the estimate of body fat. Waist is measured at the navel, so the two can't be compared."
    Measure.WAIST_TO_HEIGHT -> "Calculated by this app: your waist at the navel divided by your height. The common guide of 0.5 measures the waist a little higher, so it fits only roughly."
    Measure.BODY_FAT_ESTIMATE -> "Calculated by this app from your height and the tape, with a formula of the US Navy for adults. It can be off by 3 to 4 percentage points, so look at the change. Don't compare it with the body fat of a scale."
    else -> null
}

/** Only next to both arms: one alone has nothing to differ from. */
private fun hand(measure: Measure, data: Snapshot, hand: Side?): String? = when {
    measure !in Site.UPPER_ARM.measures || hand == null || hand == Side.BOTH || Site.UPPER_ARM.measures.any { data.newest(it) == null } -> null
    else -> "Your ${hand.title.lowercase()} hand is the dominant one, and that arm is often a little larger."
}

/** The other values of the group, a tap away. */
@Composable
fun Siblings(measure: Measure, all: List<Measure>, onSwitch: (Measure) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup(), Arrangement.spacedBy(6.dp)) {
        for (it in all) {
            val place = remember { BringIntoViewRequester() }
            if (it == measure) LaunchedEffect(measure) { place.bringIntoView() }
            Box(Modifier.bringIntoViewRequester(place).clip(CircleShape).selectable(it == measure, role = Role.Tab) { onSwitch(it) }) { Chip(it.title, it == measure) }
        }
    }
}

@Composable
private fun ValueToday(measure: Measure, data: Snapshot, app: HealthApp, onType: () -> Unit) = Card {
    val value = data.check.value(measure)
    val last = data.check.last(measure)
    if (value == null && measure.lasting && last != null) {
        Value(measure.text(last.second), size = 46)
        Soft("on ${last.first.text(data.today)}")
    } else if (value == null) {
        Missing()
        Soft(data.last(measure))
    } else {
        Value(measure.text(value), size = 46)
        val word = data.word(measure)
        if (word != null) Label(word, 15, weight = FontWeight.SemiBold, color = palette.of(measure, data.check.state(measure)))
        data.check.usual(measure)?.let { Meter(measure, value, it, Modifier.padding(top = 14.dp, bottom = 4.dp)) }
        Soft(data.usually(measure))
    }
    FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        PinButton(measure, app.tiles, app::arrange)
        if (Site.of(measure)?.suits(app.profile.sex) == true) Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onType)) { Chip("Add a value", false) }
    }
}

@Composable
private fun PulseToday(data: Snapshot, app: HealthApp) = Card {
    val usual by produceState<List<Usual?>?>(null, data) {
        value = withContext(Dispatchers.IO) {
            val since = data.today.minusDays(Usual.DAYS).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            usualByTime(app.store.heartRateByTime(since, USUAL_DAY_SLOT), 24 * 60 / USUAL_DAY_SLOT, data.today, data.order.of(Metric.HEART_RATE), data.sources.getValue(Measure.HEART_RATE)[data.today])
        }
    }
    val touch = rememberTouch(data)
    val pulse = data.pulse
    val chosen = touch.value?.let(data::pulseAt)
    if (chosen != null) Value(chosen.second ?: NONE, size = 46) else if (pulse == null) Missing() else Value(Measure.HEART_RATE.text(pulse.value), size = 46)
    val now = if (pulse == null) data.last(Measure.HEART_RATE) else "at ${clock(pulse.start, pulse.offset)}"
    Reading(touch, chosen?.first, now + if (usual?.any { it != null } == true) ". Band: what is usual at each time" else "")
    PulseChart(data, 170.dp, touch, usual)
    Box(Modifier.padding(top = 12.dp)) { PinButton(Measure.HEART_RATE, app.tiles, app::arrange) }
}

/** How a value went over a period up to [end], below the choice of that period. [more]: what else belongs to the same time. */
@Composable
fun History(data: Snapshot, app: HealthApp, measure: Measure, period: Period, end: LocalDate, onPeriod: (Period) -> Unit, onEnd: (LocalDate) -> Unit, more: @Composable () -> Unit = {}) {
    // The effort of older days is never worked out.
    Stretch(data, period, end, data.first(measure), data.since != null && measure != Measure.EFFORT, onEnd)
    Older(data, app, measure, period, end) {
        TrendCard(data, measure, period, end)
        when (period) {
            Period.MONTH -> {}
            Period.ALL -> YearsCard(data, measure) { onPeriod(Period.YEAR); onEnd(it) }
            else -> if (!measure.tape && measure != Measure.EFFORT) YearCard(data.values.getValue(measure), measure, data.today, end)
        }
        more()
    }
    BackToToday(data, if (period == Period.ALL) data.today else end, onEnd)
}

/**
 * Shows [content] once all values are read that it needs: also the period that it is compared with and the calendar below,
 * and before these what was usual, which skin temperature and scores are worked out from.
 */
@Composable
fun Older(data: Snapshot, app: HealthApp, measure: Measure, period: Period, end: LocalDate, content: @Composable () -> Unit) {
    // Today is as far as it always was: nothing waits there.
    val there = data.since == null || period != Period.ALL && (end == data.today || data.begins(measure, end) && data.reaches(minOf(period.start(end).minusDays(period.days.toLong()), end.minusDays(CALENDAR)).minusDays(Usual.DAYS)))
    LaunchedEffect(there) { if (!there) app.readAll() }
    if (there) content() else Card { Soft("Reading older values …") }
}

/** Each year with its average. A tap opens it. */
@Composable
private fun YearsCard(data: Snapshot, measure: Measure, onOpen: (LocalDate) -> Unit) {
    val years = remember(data, measure) {
        fun years(values: Map<LocalDate, Double>) = YearOfValues.of(values, data.today, measure.running)
        if (measure != Measure.BLOOD_PRESSURE) years(data.values.getValue(measure)).map { it to measure.text(it.average) }
        else years(BloodPressure.average(data.bloodPressure) { it.upper }).zip(years(BloodPressure.average(data.bloodPressure) { it.lower })) { upper, lower -> upper to pressure(upper.average, lower.average)!! }
    }
    if (years.isNotEmpty()) Card {
        Heading("Years", Modifier.padding(bottom = 6.dp))
        for ((it, average) in years) {
            Hairline()
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Show this year", role = Role.Button) { onOpen(it.end(data.today)) }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                Label("${it.year}", 16, weight = FontWeight.Medium)
                Soft(if (it.days == 1) "1 day" else "${it.days} days", Modifier.weight(1f))
                Label(average, 16, weight = FontWeight.SemiBold)
                Icon(Sign.NEXT, palette.soft, 16.dp)
            }
        }
    }
}

@Composable
private fun TrendCard(data: Snapshot, measure: Measure, period: Period, end: LocalDate) = Card {
    val trend = remember(data, measure, period, end) { data.trend(measure, period, end) }
    val touch = rememberTouch(trend)
    val average = trend.average
    val chosen = touch.value?.let(trend::at)
    if (average == null) {
        Label(if (end != data.today || data.check.value(measure) == null) "No values in this period" else "Only today so far", 18, color = palette.soft)
        return@Card
    }
    if (period == Period.ALL) {
        Soft(if (chosen != null) "Average of ${trend.time(chosen)}" else when (measure) { Measure.HEART_RATE -> "Average of each month, whole days"; Measure.MINDFULNESS -> "Average of each month, days with a session"; else -> "Average of each month" })
        val months = trend.points.mapNotNull { it.value }
        val all = listOf(measure.text(months.min()), measure.text(months.max())).distinct().let { if (it.size == 1) it[0] else "${measure.short(months.min())} to ${it[1]}" }
        Value(if (chosen == null) all else trend.points[chosen].value?.let(measure::text) ?: NONE, size = 30)
        Reading(touch, chosen?.let { "All months: $all" }, "Lowest to highest month")
        TrendChart(trend, measure, 150.dp, touch)
        Soft(listOfNotNull("A point is the average of a month", DEVICES.takeIf { trend.devices.isNotEmpty() }, gapNote(measure, trend)).joinToString(". "), Modifier.padding(top = 6.dp), 13)
        return@Card
    }
    Soft(
        when {
            // A day that is not over is no low one.
            chosen != null -> trend.time(chosen) + if (measure.running && trend.points[chosen].let { it.from == it.to && it.to == data.today }) ", so far" else ""
            measure == Measure.HEART_RATE -> "Average of whole days"
            measure == Measure.MINDFULNESS -> "Average of days with a session"
            else -> "Average"
        },
    )
    Value(if (chosen == null) measure.text(average) else trend.points[chosen].value?.let(measure::text) ?: NONE, size = 34)
    val before = when {
        // It is a difference already.
        measure == Measure.SKIN -> "Each night next to the 60 before it"
        else -> trend.change?.let { measure.change(it, "the ${period.before}").replaceFirstChar(Char::uppercase) } ?: "Nothing to compare with before"
    }
    Reading(touch, chosen?.let { "Average: ${measure.text(average)}" }, before)
    TrendChart(trend, measure, 150.dp, touch, today = end == data.today)
    Legend(period, gapNote(measure, trend))
}

/** In the place of a chosen value. */
private const val NONE = "No value"

private const val DEVICES = "Dashed line: another device from here on, so the two sides can't be compared"

@Composable
private fun Legend(period: Period, gaps: String? = null) =
    Soft(listOfNotNull("Band: what was usual at the time", "A point is the average of a week".takeIf { period == Period.YEAR }, gaps).joinToString(". "), Modifier.padding(top = 6.dp), 13)

/** The newest reading. Two numbers have no single usual range, so it shows when that was instead. */
@Composable
private fun PressureToday(data: Snapshot, app: HealthApp) = Card {
    val newest = data.pressure
    if (newest == null) Missing() else Value(newest.text, size = 46)
    Soft(if (newest == null) data.last(Measure.BLOOD_PRESSURE) else "at ${clock(newest.time, newest.offset)}")
    Box(Modifier.padding(top = 12.dp)) { PinButton(Measure.BLOOD_PRESSURE, app.tiles, app::arrange) }
}

@Composable
private fun PressureTrend(data: Snapshot, period: Period, end: LocalDate) = Card {
    val (upper, lower) = remember(data, period, end) { data.pressure(period, end) }
    val touch = rememberTouch(upper)
    val average = pressure(upper.average, lower.average)
    if (average == null) {
        Label("No values in this period", 18, color = palette.soft)
        return@Card
    }
    val chosen = touch.value?.let(upper::at)
    Soft(if (chosen == null) "Average" else upper.time(chosen))
    Value(if (chosen == null) average else pressure(upper.points[chosen].value, lower.points[chosen].value) ?: NONE, size = 34)
    Reading(touch, chosen?.let { "Average: $average" }, "Upper and lower, as the average of each ${if (period == Period.ALL) "month" else "day"}")
    PressureChart(data, period, 150.dp, touch, end)
    if (period != Period.ALL) Legend(period) else if (upper.devices.isNotEmpty()) Soft(DEVICES, Modifier.padding(top = 6.dp), 13)
}

@Composable
fun PressureChart(data: Snapshot, period: Period, height: Dp, touch: Touch?, end: LocalDate = data.today) {
    val (upper, lower) = remember(data, period, end) { data.pressure(period, end) }
    TrendChart(upper, Measure.BLOOD_PRESSURE, height, touch, second = lower, average = pressure(upper.average, lower.average), today = end == data.today)
}

/** Every blood pressure reading, because a day can have several. */
@Composable
private fun Readings(data: Snapshot, app: HealthApp, sourceName: (String) -> String, onDelete: (BloodPressure) -> Unit) {
    val all = data.bloodPressure
    if (all.isEmpty()) return
    var shown by rememberSaveable { mutableIntStateOf(MORE) }
    var open by remember(data) { mutableStateOf<BloodPressure?>(null) }
    fun time(it: BloodPressure) = "${name(it.day, data.today)}, ${clock(it.time, it.offset)}"
    Card {
        Heading("Readings")
        Soft("Tap a reading to delete it.", Modifier.padding(bottom = 8.dp))
        for (it in all.take(shown)) {
            Hairline()
            Cells(time(it), listOf(it.text)) { open = it }
        }
        More(data, app, all.size > shown) { shown += MORE }
    }
    Note("From ${all.map { it.source }.distinct().joinToString(" and ", transform = sourceName)}.")
    open?.let {
        Question("Delete this reading?", { open = null }) {
            Label("${time(it)}: ${it.text}", 16)
            Soft("From ${sourceName(it.source)}.")
            Soft(STAYS_AWAY)
            Button("Delete") { open = null; onDelete(it) }
        }
    }
}

/** What stands side by side in a table, with short names for its columns. */
private val TABLES = listOf(
    listOf(Measure.WEIGHT to "Weight, kg", Measure.BODY_FAT to "Fat, %", Measure.MUSCLE to "Muscle, %"),
    listOf(Measure.WAIST to "Waist, cm", Measure.CHEST to "Chest, cm", Measure.HIPS to "Hips, cm"),
    listOf(Measure.RIGHT_UPPER_ARM to "Right, cm", Measure.LEFT_UPPER_ARM to "Left, cm"),
    listOf(Measure.RIGHT_THIGH to "Right, cm", Measure.LEFT_THIGH to "Left, cm"),
    listOf(Measure.NECK to "Neck, cm", Measure.NARROW_WAIST to "Narrowest waist, cm"),
    listOf(Measure.WAIST_TO_HEIGHT to "Waist to height"),
    listOf(Measure.BODY_FAT_ESTIMATE to "Estimate, %"),
)

@Composable
private fun Measurements(measure: Measure, data: Snapshot, app: HealthApp, sourceName: (String) -> String, onType: (LocalDate) -> Unit, onDelete: (Measurement) -> Unit) {
    val columns = TABLES.first { table -> table.any { it.first == measure } }.filter { (it, _) -> data.values.getValue(it).isNotEmpty() }
    val days = columns.flatMap { (it, _) -> data.values.getValue(it).keys }.distinct().sortedDescending()
    var shown by rememberSaveable { mutableIntStateOf(MORE) }
    var open by remember(data) { mutableStateOf<LocalDate?>(null) }
    if (days.isNotEmpty()) Card {
        Heading(if (measure.fromTape) "Worked out" else "Measurements")
        Soft(if (measure.fromTape) "Tap a day to change or delete what was measured." else "Tap a day to change or delete a measurement.")
        Cells("Day", columns.map { it.second }, header = true)
        for (day in days.take(shown)) {
            Hairline()
            Cells(name(day, data.today), columns.map { (it, _) -> data.values.getValue(it)[day]?.let(it::short) ?: "none" }) { open = day }
        }
        More(data, app, days.size > shown) { shown += MORE }
    }
    open?.let { day -> DayQuestion(day, data, app.store, sourceName, { open = null }, { open = null; onType(day) }) { open = null; onDelete(it) } }
}

/** Lists what was measured on one [day], because it can be more than the table shows. What was typed is changed where it was typed. */
@Composable
private fun DayQuestion(day: LocalDate, data: Snapshot, store: Store, sourceName: (String) -> String, onCancel: () -> Unit, onType: () -> Unit, onDelete: (Measurement) -> Unit) {
    val found by produceState<List<Measurement>?>(null, day, data) { value = withContext(Dispatchers.IO) { store.measurements(day) } }
    val (typed, read) = (found ?: return).partition { it.source == TYPED }
    fun values(all: List<Measurement>) = Group.BODY.measures.mapNotNull { measure -> all.firstNotNullOfOrNull { it.values[measure.metric] }?.let { "${measure.inText} ${measure.text(it)}" } }.joinToString().replaceFirstChar(Char::uppercase)
    Question("Measured on ${day.text(data.today)}", onCancel) {
        if (typed.isNotEmpty()) {
            Label(values(typed), 16)
            Soft("From ${sourceName(TYPED)}.")
            Button("Change or delete", onClick = onType)
        }
        for (it in read) {
            Label("${clock(it.time, it.offset)}: ${values(listOf(it))}", 16)
            Soft("From ${sourceName(it.source)}.")
            Button("Delete") { onDelete(it) }
        }
        if (read.isNotEmpty()) Soft(STAYS_AWAY)
    }
}

private fun name(day: LocalDate, today: LocalDate) = if (day == today) "Today" else day.text(today)

/** Shows more of a list. What is not read yet is read for it. */
@Composable
private fun More(data: Snapshot, app: HealthApp, more: Boolean, onMore: () -> Unit) {
    if (more || data.since != null) Button("Show more", Modifier.padding(top = 8.dp)) {
        if (!more) app.readAll()
        onMore()
    }
}

@Composable
private fun Cells(first: String, rest: List<String>, header: Boolean = false, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = "Open", onClick = onClick).heightIn(min = 48.dp)).padding(vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val size = if (header) 13 else 15
    val color = if (header) palette.soft else palette.ink
    Label(first, size, Modifier.weight(1f), color = color)
    for (it in rest) Label(it, size, Modifier.weight(1f), color = if (it == "none") palette.soft else color, align = TextAlign.End)
}
