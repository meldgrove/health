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
    measure: Measure, data: Snapshot, app: HealthApp, period: Period, sourceName: (String) -> String, appName: (String) -> String,
    onPeriod: (Period) -> Unit, onSwitch: (Measure) -> Unit, onType: (LocalDate, Measure?) -> Unit, onBack: () -> Unit,
) = Screen {
    PageTitle(measure.title, data.today.format(LONG_DAY), onBack)
    Siblings(measure, data.shown(measure.group.measures), onSwitch)
    when (measure) {
        Measure.HEART_RATE -> PulseToday(data, app)
        Measure.ACTIVITIES -> {
            Row { PinButton(measure, app.tiles, app::arrange) }
            ActivitiesPage(data, app.store, app.zones, appName, app::choose, app::delete)
            return@Screen
        }
        Measure.BLOOD_PRESSURE -> {
            PressureToday(data, app)
            PeriodBar(period, onPeriod)
            PressureTrend(data, period)
            Readings(data, sourceName) { app.delete { delete(it) } }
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
        Reading(touch.value?.let(data::stepReading), "Band: what is usual at each time")
        StepsChart(data, 130.dp, touch)
    }
    PeriodBar(period, onPeriod)
    TrendCard(data, measure, period)
    if (period != Period.MONTH && !measure.tape) YearCard(data.values.getValue(measure), measure, data.today)
    if (measure.group == Group.BODY) Measurements(measure, data, app.store, sourceName, { onType(it, null) }) { app.delete { delete(it) } }
    if (!measure.fromTape) data.newest(measure)?.let { Note("From ${sourceName(data.days.getValue(measure).getValue(it).source)}.") }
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
        Soft("on ${last.first.format(DAY_MONTH)}")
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
    if (pulse == null) Missing() else Value(Measure.HEART_RATE.text(pulse.value), size = 46)
    val now = if (pulse == null) data.last(Measure.HEART_RATE) else "at ${clock(pulse.start, pulse.offset)}"
    Reading(touch.value?.let(data::reading), now + if (usual?.any { it != null } == true) ". Band: what is usual at each time" else "")
    PulseChart(data, 170.dp, touch, usual)
    Box(Modifier.padding(top = 12.dp)) { PinButton(Measure.HEART_RATE, app.tiles, app::arrange) }
}

@Composable
fun TrendCard(data: Snapshot, measure: Measure, period: Period) = Card {
    val trend = remember(data, measure, period) { data.trend(measure, period) }
    val touch = rememberTouch(trend)
    val average = trend.average
    if (average == null) {
        Label(if (data.check.value(measure) == null) "No values in this period" else "Only today so far", 18, color = palette.soft)
        return@Card
    }
    Soft(when (measure) { Measure.HEART_RATE -> "Average of whole days"; Measure.MINDFULNESS -> "Average of days with a session"; else -> "Average" })
    Value(measure.text(average), size = 34)
    val before = when {
        // It is a difference already.
        measure == Measure.SKIN -> "Each night next to the 60 before it"
        else -> trend.change?.let { measure.change(it, "the ${period.before}").replaceFirstChar(Char::uppercase) } ?: "Nothing to compare with before"
    }
    Reading(touch.value?.let { trend.reading(it, measure) }, before)
    TrendChart(trend, measure, 150.dp, touch)
    Legend(period, gapNote(measure, trend))
}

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
private fun PressureTrend(data: Snapshot, period: Period) = Card {
    val (upper, lower) = remember(data, period) { data.pressure(period) }
    val touch = rememberTouch(upper)
    val average = pressure(upper.average, lower.average)
    if (average == null) {
        Label("No values in this period", 18, color = palette.soft)
        return@Card
    }
    Soft("Average")
    Value(average, size = 34)
    Reading(touch.value?.let { at -> upper.reading(at) { pressure(upper.points[it].value, lower.points[it].value) } }, "Upper and lower, as the average of each day")
    PressureChart(data, period, 150.dp, touch)
    Legend(period)
}

@Composable
fun PressureChart(data: Snapshot, period: Period, height: Dp, touch: Touch?) {
    val (upper, lower) = remember(data, period) { data.pressure(period) }
    TrendChart(upper, Measure.BLOOD_PRESSURE, height, touch, second = lower, average = pressure(upper.average, lower.average))
}

/** Every blood pressure reading, because a day can have several. */
@Composable
private fun Readings(data: Snapshot, sourceName: (String) -> String, onDelete: (BloodPressure) -> Unit) {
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
        if (all.size > shown) Button("Show more", Modifier.padding(top = 8.dp)) { shown += MORE }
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
private fun Measurements(measure: Measure, data: Snapshot, store: Store, sourceName: (String) -> String, onType: (LocalDate) -> Unit, onDelete: (Measurement) -> Unit) {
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
        if (days.size > shown) Button("Show more", Modifier.padding(top = 8.dp)) { shown += MORE }
    }
    open?.let { day -> DayQuestion(day, data, store, sourceName, { open = null }, { open = null; onType(day) }) { open = null; onDelete(it) } }
}

/** Lists what was measured on one [day], because it can be more than the table shows. What was typed is changed where it was typed. */
@Composable
private fun DayQuestion(day: LocalDate, data: Snapshot, store: Store, sourceName: (String) -> String, onCancel: () -> Unit, onType: () -> Unit, onDelete: (Measurement) -> Unit) {
    val found by produceState<List<Measurement>?>(null, day, data) { value = withContext(Dispatchers.IO) { store.measurements(day) } }
    val (typed, read) = (found ?: return).partition { it.source == TYPED }
    fun values(all: List<Measurement>) = Group.BODY.measures.mapNotNull { measure -> all.firstNotNullOfOrNull { it.values[measure.metric] }?.let { "${measure.inText} ${measure.text(it)}" } }.joinToString().replaceFirstChar(Char::uppercase)
    Question("Measured on ${day.format(DAY_MONTH)}", onCancel) {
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

private fun name(day: LocalDate, today: LocalDate) = if (day == today) "Today" else day.format(DAY_MONTH)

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
