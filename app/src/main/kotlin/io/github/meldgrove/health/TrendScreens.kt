package io.github.meldgrove.health

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Trend
import java.time.LocalDate

private val BODY = listOf(Measure.WEIGHT, Measure.BODY_FAT, Measure.MUSCLE)

@Composable
fun TrendsScreen(data: Snapshot, period: Period, onPeriod: (Period) -> Unit) = Screen {
    Title("Trends")
    PeriodBar(period, onPeriod)
    for (measure in listOf(Measure.SLEEP, Measure.HRV, Measure.RESTING, Measure.STEPS, Measure.WEIGHT)) TrendCard(data, measure, period)
    Note(if (period == Period.YEAR) "Each point is the average of a week. A gap means there is no value." else "A gap means there is no value.")
}

@Composable
fun BodyScreen(data: Snapshot, period: Period, sourceName: (String) -> String, onPeriod: (Period) -> Unit) = Screen {
    Title("Body")
    PeriodBar(period, onPeriod)
    for (measure in BODY) TrendCard(data, measure, period)
    val values = BODY.map(data.values::getValue)
    val days = values.flatMap { it.keys }.distinct().sortedDescending().take(10)
    if (days.isNotEmpty()) Card {
        Label("Measurements", 16, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        Cells("Day", listOf("Weight, kg", "Fat, %", "Muscle, %"), header = true)
        for (day in days) {
            Hairline()
            Cells(name(day, data.today), BODY.zip(values).map { (measure, all) -> all[day]?.let(measure::short) ?: "none" })
        }
    }
    val sources = BODY.flatMap { data.days.getValue(it).values }.map { it.source }.distinct()
    if (sources.isNotEmpty()) Note("From ${sources.joinToString(" and ", transform = sourceName)}.")
}

private fun name(day: LocalDate, today: LocalDate) = if (day == today) "Today" else day.format(DAY_MONTH)

@Composable
private fun Cells(first: String, rest: List<String>, header: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
    val size = if (header) 13 else 15
    val color = if (header) palette.soft else palette.ink
    Label(first, size, Modifier.weight(1f), color = color)
    for (it in rest) Label(it, size, Modifier.weight(1f), color = if (it == "none") palette.soft else color, align = TextAlign.End)
}

@Composable
private fun TrendCard(data: Snapshot, measure: Measure, period: Period) = Card {
    val trend = remember(data, period) { Trend.of(data.values.getValue(measure), period, data.today, running = measure == Measure.STEPS) }
    var touched by remember(trend) { mutableStateOf<Trend.Point?>(null) }
    val point = touched
    val right = when {
        point != null -> (if (point.from == point.to) "" else "week to ") + point.to.format(DAY_MONTH) + " · " + (point.value?.let(measure::text) ?: "no value")
        trend.change != null -> measure.change(trend.change!!, period.before)
        else -> ""
    }
    Head(measure.title, right)
    val average = trend.average
    if (average == null) Label("No values in this period", 18, color = palette.soft)
    else {
        Value(measure.text(average), Modifier.padding(top = 2.dp, bottom = 8.dp), after = " average")
        TrendChart(trend, period, measure == Measure.STEPS, palette.of(measure), 60.dp, "${measure.title}, ${period.title}: average ${measure.text(average)}. $right") { touched = it }
    }
}
