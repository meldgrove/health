package io.github.meldgrove.health

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Marks
import io.github.meldgrove.health.core.Period

/** Several values over the same days. */
@Composable
fun SideBySideScreen(data: Snapshot, marks: List<Marks>, onBack: () -> Unit) = Screen {
    PageTitle("Side by side", "Several values on the same days", onBack)
    Values(data, marks)
}

@Composable
private fun Values(data: Snapshot, marks: List<Marks>) = Card {
    var chosen by rememberSaveable { mutableStateOf("SLEEP,HRV,STEPS") }
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    val names = chosen.split(',').toSet()
    FlowRow(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for (measure in DayCheck.MAIN) {
            val on = measure.name in names
            Box(Modifier.clip(CircleShape).toggleable(on, role = Role.Checkbox) { chosen = (if (on) names - measure.name else names + measure.name).joinToString(",") }) { Chip(measure.title, on) }
        }
    }
    Switch((Period.entries - Period.ALL).map { it to it.title }, period) { period = it }
    var marked by rememberSaveable { mutableStateOf<String?>(null) }
    // A year has a point per week, which a single day can't mark.
    val begin = data.today.minusDays(period.days - 1L)
    val there = if (period == Period.YEAR) emptyList() else marks.filter { all -> all.days.any { it >= begin } }
    val mark = there.find { it.name == marked }
    if (there.isNotEmpty()) {
        Soft("Mark days", Modifier.padding(top = 14.dp, bottom = 6.dp), 13)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            for (it in there) Box(Modifier.clip(CircleShape).toggleable(it == mark, role = Role.Checkbox) { on -> marked = if (on) it.name else null }) { Chip(it.title, it == mark) }
        }
        if (mark != null) mark.days.count { it >= begin }.let { Soft("${mark.after}${mark.detail?.let { ", $it" }.orEmpty()}: $it ${if (it == 1) "night" else "nights"}, marked on the morning after", Modifier.padding(top = 8.dp), 13) }
    }
    val shown = DayCheck.MAIN.filter { it.name in names }
    // One tap reads all of them.
    val touch = rememberTouch(data, period)
    if (shown.isEmpty()) Soft("Choose at least one value.", Modifier.padding(top = 14.dp))
    val trends = remember(data, chosen, period) { shown.map { data.trend(it, period) } }
    shown.forEachIndexed { i, measure ->
        val trend = trends[i]
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Name(measure, Modifier.weight(1f))
            val at = touch.value
            if (at != null) Chosen(trend.reading(at, measure), touch, size = 13) else Soft(trend.average?.let { "average ${measure.text(it)}" } ?: "no values", size = 13)
        }
        TrendChart(trend, measure, 64.dp, touch, dates = i == shown.lastIndex, marks = mark?.days.orEmpty())
    }
    val gaps = shown.zip(trends).firstNotNullOfOrNull { (measure, trend) -> gapNote(measure, trend) }
    if (shown.isNotEmpty()) Soft(listOfNotNull(gaps, "Tap a chart to read the same day in all of them.").joinToString(". "), Modifier.padding(top = 8.dp), 13)
}
