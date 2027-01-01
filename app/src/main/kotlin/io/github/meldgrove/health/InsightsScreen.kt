package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Connection
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Outcome
import io.github.meldgrove.health.core.Period
import kotlin.random.Random

/** What happens on the same days. It shows what goes along with what, and never says why. */
@Composable
fun InsightsScreen(data: Snapshot, findings: List<Finding>, onSettings: () -> Unit) = Screen {
    Title("Insights", "What happens on the same days") { SettingsButton(onSettings) }
    SideBySide(data)
    Card {
        Heading("Two kinds of days")
        Soft("The last ${Connection.DAYS} days. Each dot is one day, the line is the middle one. Below are the lowest and the highest day.", Modifier.padding(top = 2.dp))
        for (it in data.connections) {
            Label(it.measure.title, 16, Modifier.padding(top = 18.dp, bottom = 2.dp).semantics { heading() }, FontWeight.SemiBold)
            Comparison(it)
        }
        Soft(ALONG + if (data.connections.any { it.enough && it.few }) " Few days on one side say little." else "", Modifier.padding(top = 16.dp), 13)
        LeftOut(data.unusual(Connection.DAYS))
    }
    if (findings.isNotEmpty()) FromJournal(findings, data.unusual(Finding.DAYS))
}

@Composable
private fun LeftOut(nights: Int) {
    if (nights > 0) Soft(if (nights == 1) "1 unusual night is left out." else "$nights unusual nights are left out.", Modifier.padding(top = 6.dp), 13)
}

/** The answers about a day next to the night after it. Says just as clearly where there is nothing to see. */
@Composable
private fun FromJournal(findings: List<Finding>, unusual: Int) = Card {
    Heading("From your journal")
    Soft("The last ${Finding.DAYS} days: your answers about a day, next to the night after it.", Modifier.padding(top = 2.dp))
    val (clear, rest) = findings.partition { it.clear.isNotEmpty() }
    val (unclear, missing) = rest.partition { it.unclear.isNotEmpty() }
    for (finding in clear) {
        Label(finding.question.title, 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
        for (it in finding.clear) {
            Label(it.outcome.title, 14, Modifier.padding(top = 10.dp), FontWeight.Medium)
            Sides(it.more, it.less, it.outcome.measure?.let(palette::of) ?: palette.soft, it.outcome::text)
        }
        if (finding.clear.size > 1) Soft("All of these go with the same answer, so it is one finding, not ${finding.clear.size}.", Modifier.padding(top = 8.dp), 13)
        if (finding.unclear.isNotEmpty()) Soft("No clear difference: " + finding.unclear.joinToString { it.outcome.title.replaceFirstChar { first -> if (it.outcome == Outcome.HRV) first else first.lowercaseChar() } } + ".", Modifier.padding(top = 8.dp), 13)
    }
    if (unclear.isNotEmpty()) {
        Label("No clear difference", 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
        Soft(unclear.joinToString { it.question.title }, Modifier.padding(top = 2.dp))
    }
    if (missing.isNotEmpty()) {
        Label("Not enough nights yet", 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
        Soft("Needs ${Finding.ENOUGH} nights of each kind, such as with and without, and some of both in the older and the newer half. So far:", Modifier.padding(top = 2.dp), 13)
        Soft(missing.joinToString { "${it.question.title} (${if (it.nights < Finding.ENOUGH) "${it.nights}" else "too few in one half"})" }, Modifier.padding(top = 4.dp))
    }
    Soft("A difference shows only if chance alone would hardly make it, and if the older and the newer half of the nights agree. " + ALONG, Modifier.padding(top = 16.dp), 13)
    LeftOut(unusual)
}

const val ALONG = "These values go along with each other. That does not show that one causes the other."

@Composable
private fun SideBySide(data: Snapshot) = Card {
    var chosen by rememberSaveable { mutableStateOf("SLEEP,HRV,STEPS") }
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    val names = chosen.split(',').toSet()
    Heading("Side by side")
    FlowRow(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for (measure in DayCheck.MAIN) {
            val on = measure.name in names
            Box(Modifier.clip(CircleShape).toggleable(on, role = Role.Checkbox) { chosen = (if (on) names - measure.name else names + measure.name).joinToString(",") }) { Chip(measure.title, on) }
        }
    }
    PeriodBar(period) { period = it }
    val shown = DayCheck.MAIN.filter { it.name in names }
    // One finger reads all of them.
    val touch = rememberTouch(data, period)
    if (shown.isEmpty()) Soft("Choose at least one value.", Modifier.padding(top = 14.dp))
    val trends = remember(data, chosen, period) { shown.map { data.trend(it, period) } }
    shown.forEachIndexed { i, measure ->
        val trend = trends[i]
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Name(measure, Modifier.weight(1f))
            Soft(touch.value?.let { trend.reading(it, measure) } ?: trend.average?.let { "average ${measure.text(it)}" } ?: "no values", size = 13)
        }
        TrendChart(trend, measure, 64.dp, touch, dates = i == shown.lastIndex)
    }
    val gaps = shown.zip(trends).firstNotNullOfOrNull { (measure, trend) -> gapNote(measure, trend) }
    if (shown.isNotEmpty()) Soft(listOfNotNull(gaps, "Hold a finger on a chart to read the same day in all of them.").joinToString(". "), Modifier.padding(top = 8.dp), 13)
}

/** The days of both sides as dots on one scale, with the middle value of each, and the ends of the scale. */
@Composable
fun Comparison(connection: Connection) {
    val sides = listOf(connection.first, connection.second)
    if (connection.enough) Sides(connection.first, connection.second, palette.of(connection.measure), connection.measure::text)
    else Soft("Needs ${Connection.ENOUGH} days of each kind. So far: " + sides.joinToString { "${it.name.replaceFirstChar(Char::lowercase)} (${it.values.size})" } + ".")
}

@Composable
private fun Sides(first: Connection.Side, second: Connection.Side, color: Color, text: (Double) -> String) = Column {
    val sides = listOf(first, second)
    val all = sides.flatMap { it.values }
    val low = all.min()
    val span = (all.max() - low).takeIf { it > 0 } ?: 1.0
    for ((i, side) in sides.withIndex()) {
        val middle = side.middle!!
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Soft("${side.name} (${side.values.size})", Modifier.weight(1f))
            Label(text(middle), 15, weight = FontWeight.SemiBold)
        }
        Chart("${side.name}: ${side.values.size} days, middle value ${text(middle)}", 26.dp, null, axis = 0.dp) {
            val edge = 5.dp.toPx()
            fun x(value: Double) = edge + (wide - 2 * edge) * ((value - low) / span).toFloat()
            grid(plot / 2)
            // Equal values would lie on each other, so each dot is moved up or down a little.
            val random = Random(i)
            for (it in side.values) drawCircle(color.copy(alpha = if (i == 0) .6f else .35f), 3.dp.toPx(), Offset(x(it), plot / 2 + (random.nextFloat() - .5f) * 14.dp.toPx()))
            drawRoundRect(colors.ink, Offset(x(middle) - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), plot), CornerRadius(1.5.dp.toPx()))
        }
    }
    // The left end is the lowest day, which would be taken for 0 without a number.
    val ends = listOf(text(low), text(all.max()))
    Row(Modifier.fillMaxWidth().padding(top = 2.dp).clearAndSetSemantics { contentDescription = "Lowest ${ends.first()}, highest ${ends.last()}" }, Arrangement.SpaceBetween) {
        for (it in ends.distinct()) Soft(it, size = 13)
    }
}
