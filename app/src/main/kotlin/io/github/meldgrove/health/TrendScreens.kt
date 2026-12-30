package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Trend
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** So many days the table shows at first, and more with each tap. */
private const val MORE = 10
private val TRENDS = listOf(
    Measure.SLEEP, Measure.HRV, Measure.HRV_SDNN, Measure.RESTING, Measure.BREATHING, Measure.OXYGEN, Measure.SKIN, Measure.VO2_MAX,
    Measure.STEPS, Measure.MINDFULNESS, Measure.WEIGHT,
)
private val BODY = listOf(Measure.WEIGHT, Measure.BODY_FAT, Measure.MUSCLE)

@Composable
fun TrendsScreen(data: Snapshot, period: Period, onPeriod: (Period) -> Unit) = Screen {
    Title("Trends")
    PeriodBar(period, onPeriod)
    for (measure in data.shown(TRENDS)) TrendCard(data, measure, period)
    Note(if (period == Period.YEAR) "Each point is the average of a week. A gap means there is no value." else "A gap means there is no value.")
}

@Composable
fun BodyScreen(
    data: Snapshot, store: Store, period: Period, sourceName: (String) -> String, onDelete: (Measurement) -> Unit, onDeleteReading: (BloodPressure) -> Unit, onPeriod: (Period) -> Unit,
) = Screen {
    Title("Body")
    PeriodBar(period, onPeriod)
    for (measure in BODY) TrendCard(data, measure, period)
    val values = BODY.map(data.values::getValue)
    val days = values.flatMap { it.keys }.distinct().sortedDescending()
    var shown by rememberSaveable { mutableIntStateOf(MORE) }
    var open by remember(data) { mutableStateOf<LocalDate?>(null) }
    if (days.isNotEmpty()) Card {
        Label("Measurements", 16, weight = FontWeight.SemiBold)
        Soft("Tap a day to delete a measurement.")
        Cells("Day", listOf("Weight, kg", "Fat, %", "Muscle, %"), header = true)
        for (day in days.take(shown)) {
            Hairline()
            Cells(name(day, data.today), BODY.zip(values).map { (measure, all) -> all[day]?.let(measure::short) ?: "none" }) { open = day }
        }
        if (days.size > shown) Button("Show more", Modifier.padding(top = 8.dp)) { shown += MORE }
    }
    open?.let { day -> DayQuestion(day, data, store, sourceName, { open = null }) { open = null; onDelete(it) } }
    val sources = BODY.flatMap { data.days.getValue(it).values }.map { it.source }.distinct()
    if (data.bloodPressure.isNotEmpty()) PressureCard(data, period, sourceName, onDeleteReading)
    if (sources.isNotEmpty()) Note("Weight, fat and muscle from ${sources.joinToString(" and ", transform = sourceName)}.")
}

/** Lists what was measured on one [day], because it can be more than the table shows. */
@Composable
private fun DayQuestion(day: LocalDate, data: Snapshot, store: Store, sourceName: (String) -> String, onCancel: () -> Unit, onDelete: (Measurement) -> Unit) {
    val found by produceState<List<Measurement>?>(null, day, data) { value = withContext(Dispatchers.IO) { store.measurements(day) } }
    val measurements = found ?: return
    Question("Delete a measurement?", onCancel) {
        for (it in measurements) {
            Label("${name(day, data.today)}, ${clock(it.time, it.offset)}: " + BODY.mapNotNull { measure -> it.values[measure.metric]?.let { "${measure.title.lowercase()} ${measure.text(it)}" } }.joinToString(), 16)
            Soft("From ${sourceName(it.source)}.")
            Button("Delete") { onDelete(it) }
        }
        Soft(STAYS_AWAY)
    }
}

private fun name(day: LocalDate, today: LocalDate) = if (day == today) "Today" else day.format(DAY_MONTH)

@Composable
private fun Cells(first: String, rest: List<String>, header: Boolean = false, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = "Delete a measurement", onClick = onClick).heightIn(min = 48.dp)).padding(vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val size = if (header) 13 else 15
    val color = if (header) palette.soft else palette.ink
    Label(first, size, Modifier.weight(1f), color = color)
    for (it in rest) Label(it, size, Modifier.weight(1f), color = if (it == "none") palette.soft else color, align = TextAlign.End)
}

@Composable
private fun TrendCard(data: Snapshot, measure: Measure, period: Period) = Card {
    val trend = remember(data, period) { Trend.of(data.values.getValue(measure), period, data.today, running = measure.adds) }
    var touched by remember(trend) { mutableStateOf<Trend.Point?>(null) }
    val point = touched
    val right = when {
        point != null -> moment(point) + (point.value?.let(measure::text) ?: "no value")
        // It is a difference already.
        measure == Measure.SKIN -> "vs. 60 days before"
        trend.change != null -> measure.change(trend.change!!, period.before)
        else -> ""
    }
    Head(measure.title, right)
    val average = trend.average
    if (average == null) Label("No values in this period", 18, color = palette.soft)
    else {
        Value(measure.text(average), Modifier.padding(top = 2.dp, bottom = 8.dp), after = if (measure == Measure.MINDFULNESS) " average on days with a session" else " average")
        TrendChart(listOf(trend), period, measure.adds, palette.of(measure), 60.dp, "${measure.title}, ${period.title}: average ${measure.text(average)}. $right") { touched = it }
    }
    explanation(measure)?.let { Soft(it, Modifier.padding(top = 4.dp), 13) }
}

private fun moment(point: Trend.Point) = (if (point.from == point.to) "" else "week to ") + point.to.format(DAY_MONTH) + " · "

/** What the name alone does not tell. */
private fun explanation(measure: Measure): String? = when (measure) {
    Measure.HRV_SDNN -> "Calculated in another way than RMSSD. The two can't be compared."
    Measure.BREATHING, Measure.OXYGEN -> "The average during sleep."
    Measure.SKIN -> "Calculated: the average during sleep minus your usual one."
    Measure.VO2_MAX -> "Most devices estimate it from pulse and pace."
    else -> null
}

@Composable
private fun PressureCard(data: Snapshot, period: Period, sourceName: (String) -> String, onDelete: (BloodPressure) -> Unit) = Card {
    val readings = data.bloodPressure
    val upper = remember(data, period) { Trend.of(BloodPressure.average(readings) { it.upper }, period, data.today) }
    val lower = remember(data, period) { Trend.of(BloodPressure.average(readings) { it.lower }, period, data.today) }
    var touched by remember(upper) { mutableStateOf<Trend.Point?>(null) }
    fun text(high: Double?, low: Double?) = if (high == null || low == null) null else BloodPressure.text(high, low)
    val right = touched?.let { point -> moment(point) + (text(point.value, lower.points.first { it.from == point.from }.value) ?: "no value") } ?: ""
    Head("Blood pressure", right)
    val average = text(upper.average, lower.average)
    if (average == null) Label("No values in this period", 18, color = palette.soft)
    else {
        Value(average, Modifier.padding(top = 2.dp, bottom = 8.dp), after = " average")
        TrendChart(listOf(upper, lower), period, false, palette.heart, 90.dp, "Blood pressure, ${period.title}: average $average. $right") { touched = it }
    }
    var shown by rememberSaveable { mutableIntStateOf(MORE) }
    var open by remember(data) { mutableStateOf<BloodPressure?>(null) }
    fun time(it: BloodPressure) = "${name(it.day, data.today)}, ${clock(it.time, it.offset)}"
    Soft("Tap a reading to delete it.", Modifier.padding(top = 8.dp))
    Cells("Reading", listOf("mmHg"), header = true)
    for (it in readings.take(shown)) {
        Hairline()
        Cells(time(it), listOf(BloodPressure.text(it.upper, it.lower).substringBefore(' '))) { open = it }
    }
    if (readings.size > shown) Button("Show more", Modifier.padding(top = 8.dp)) { shown += MORE }
    open?.let {
        Question("Delete this reading?", { open = null }) {
            Label("${time(it)}: ${BloodPressure.text(it.upper, it.lower)}", 16)
            Soft("From ${sourceName(it.source)}.")
            Soft(STAYS_AWAY)
            Button("Delete") { open = null; onDelete(it) }
        }
    }
    Soft("From ${readings.map { it.source }.distinct().joinToString(" and ", transform = sourceName)}.", Modifier.padding(top = 8.dp), 13)
}
