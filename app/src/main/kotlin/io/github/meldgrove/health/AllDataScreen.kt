package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Trend
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.time
import kotlinx.coroutines.launch

/** The newest days of a trend, for a small picture. */
fun Trend.lastDays(count: Int) = copy(points = points.takeLast(count))

/** Every value of the app in its group: today, or the average of a period. */
@Composable
fun AllDataScreen(data: Snapshot, onSources: () -> Unit, onOpen: (Measure) -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val places = remember { mutableMapOf<Group, Int>() }
    var period by rememberSaveable { mutableStateOf<Period?>(null) }
    Screen(scroll = scroll) {
        Title("All data", "${data.shown(Measure.entries).size} values in ${Group.entries.size} groups")
        Switch(listOf<Pair<Period?, String>>(null to "Today") + Period.entries.map { it to it.title }, period) { period = it }
        SideBySideText {
            // With large text they take a second row, so that no word breaks.
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                for (group in Group.entries) Box(
                    Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Go to ${group.title}") { scope.launch { places[group]?.let { scroll.animateScrollTo(it) } } },
                ) { Chip(group.title, false, sides = 10.dp) }
            }
        }
        period?.let {
            val before = remember(data, it) { Measure.entries.any { measure -> data.trend(measure, it).change != null } }
            Note(if (before) "Averages, and the change from the ${it.before}." else "Averages. There is no ${it.before} to compare with yet.")
        }
        for (group in Group.entries) Card(Modifier.onGloballyPositioned { places[group] = it.positionInParent().y.toInt() }) {
            Row(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Icon(group.sign)
                Label(group.title, 18, Modifier.semantics { heading() }, FontWeight.SemiBold)
            }
            for (measure in data.shown(group.measures)) {
                Hairline()
                Line(data, measure, period) { onOpen(measure) }
            }
        }
        Card(onClick = onSources) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Icon(Sign.SOURCES)
                Column(Modifier.weight(1f)) {
                    Label("Sources", 16, weight = FontWeight.SemiBold)
                    Soft("What the app may read, and what has arrived")
                }
                Icon(Sign.NEXT, size = 18.dp)
            }
        }
    }
}

@Composable
private fun Line(data: Snapshot, measure: Measure, period: Period?, onOpen: () -> Unit) {
    val trend = remember(data, period) { data.trend(measure, period ?: Period.MONTH).let { if (period == null && !measure.tape) it.lastDays(14) else it } }
    val value: String?
    val below: String
    if (period != null) {
        val days = trend.points.first().from.let { first -> data.values.getValue(measure).filterKeys { it >= first && it <= data.today } }
        if (measure == Measure.BLOOD_PRESSURE) {
            value = data.pressure(period).let { (upper, lower) -> pressure(upper.average, lower.average) }
            below = ""
        } else if (measure.sessions) {
            value = when (days.size) { 0 -> null; 1 -> "1 day"; else -> "${days.size} days" }
            below = if (days.isEmpty()) "" else "${time(days.values.sum().toLong())} in total"
        } else {
            value = trend.average?.let(measure::text)
            // The skin temperature is a difference already.
            below = if (value == null || measure == Measure.SKIN) "" else trend.change?.let { measure.change(it) ?: "No change" } ?: if (measure == Measure.EFFORT && period == Period.YEAR) "Last 3 months" else ""
        }
    } else when {
        measure == Measure.HEART_RATE && data.pulse != null -> {
            value = measure.text(data.pulse.value)
            below = "at ${clock(data.pulse.start, data.pulse.offset)}"
        }
        measure == Measure.BLOOD_PRESSURE && data.pressure != null -> {
            value = data.pressure!!.text
            below = "at ${clock(data.pressure!!.time, data.pressure!!.offset)}"
        }
        measure.lasting && data.check.value(measure) == null && data.check.last(measure) != null -> {
            val (day, last) = data.check.last(measure)!!
            value = measure.text(last)
            below = "on ${day.format(DAY_MONTH)}"
        }
        measure == Measure.HEART_RATE || data.check.value(measure) == null -> {
            value = null
            below = data.last(measure)
        }
        else -> {
            value = measure.text(data.check.value(measure)!!)
            below = if (measure == Measure.ACTIVITIES) data.activities.find { dayOf(it.session.start, it.session.offset) == data.today }?.let { "${it.name} at ${clock(it.session.start, it.session.offset)}" } ?: "" else data.word(measure) ?: ""
        }
    }
    val differs = period == null && data.differs(measure)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Label(measure.title, 16, weight = FontWeight.Medium)
            if (below.isNotEmpty()) Label(below, 13, weight = if (differs) FontWeight.SemiBold else FontWeight.Normal, color = if (differs) palette.of(measure, data.check.state(measure)) else palette.soft)
        }
        if (LocalDensity.current.fontScale <= 1.4f && measure != Measure.BLOOD_PRESSURE) {
            val usual = if (measure == Measure.STEPS || measure == Measure.EFFORT) remember(data) { Usual.of(data.values.getValue(measure), data.today) } else data.check.usual(measure)
            Spark(trend, usual, measure, Modifier.size(64.dp, 32.dp))
        }
        Box(Modifier.heightIn(min = 24.dp).weight(.85f), Alignment.CenterEnd) {
            if (value != null) Value(value, size = 19) else Soft("No value", align = TextAlign.End)
        }
    }
}
