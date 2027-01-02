package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Change
import io.github.meldgrove.health.core.Factor
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Outcome
import io.github.meldgrove.health.core.Question
import io.github.meldgrove.health.core.Rating
import io.github.meldgrove.health.core.listed
import io.github.meldgrove.health.core.median
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.random.Random

/** One factor: what is behind a difference, or why none is shown. [first]: the value to begin with. */
@Composable
fun FindingScreen(data: Snapshot, factor: Factor, finding: Finding?, first: Outcome, onBack: () -> Unit) = Screen {
    PageTitle(factor.after, finding?.detail.orEmpty(), onBack)
    val all = finding?.compared.orEmpty().filter { it.nights.isNotEmpty() || it.outcome == first }
    // The answers may have been deleted since.
    if (finding == null || all.isEmpty()) return@Screen DashedCard { Label("Nothing to compare", 17, weight = FontWeight.SemiBold) }
    var chosen by rememberSaveable { mutableStateOf(first) }
    val compared = finding[chosen] ?: all.first()
    if (all.size > 1) FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for ((outcome) in all) Box(Modifier.clip(CircleShape).selectable(outcome == compared.outcome, role = Role.Tab) { chosen = outcome }) { Chip(outcome.title, outcome == compared.outcome) }
    }
    val color = compared.outcome.measure?.let(palette::of) ?: palette.ink
    Card {
        Label(compared.outcome.title, 15)
        when (compared.clear) {
            true -> Label(compared.difference, 30, Modifier.padding(top = 2.dp), FontWeight.SemiBold, palette.of(compared.meaning))
            false -> Label("No clear difference", 24, Modifier.padding(top = 2.dp), FontWeight.SemiBold)
            null -> {
                Label("Not enough nights yet", 24, Modifier.padding(top = 2.dp), FontWeight.SemiBold)
                Needed(compared)
            }
        }
        if (compared.clear != null) Sides(compared.more, compared.less, color, compared.outcome::text)
    }
    if (compared.clear != null) Nights(data, compared, color)
    Counts(data, finding, compared)
}

/** Every night where it was, and the middle of each kind in the older and the newer half. */
@Composable
private fun Nights(data: Snapshot, compared: Finding.Compared, color: Color) = Card {
    val outcome = compared.outcome
    val touch = rememberTouch(compared)
    val begin = data.today.minusDays(Finding.DAYS - 1)
    fun ago(night: Finding.Counted) = ChronoUnit.DAYS.between(begin, night.day) / (Finding.DAYS - 1f)
    Heading("Night by night")
    val chosen = touch.value?.let { at -> compared.nights.minBy { abs(ago(it) - at.x) } }
    Reading(
        touch, chosen?.let { "${it.day.format(DAY_MONTH)} · ${if (it.more) compared.moreName else compared.lessName} · ${outcome.text(it.value)}" },
        "The lines are the middle of each kind, in the older and the newer half",
    )
    Chart("${outcome.title} on ${compared.nights.size} nights, each with its kind", 140.dp, touch, right = 40.dp, line = false) {
        // The same place as a tap looks for.
        fun x(night: Finding.Counted) = wide * ago(night)
        val measure = outcome.measure
        val (low, high) = measure?.scale(compared.nights.map { it.value }) ?: (Rating.SCALE.first.toDouble() to Rating.SCALE.last.toDouble())
        val scale = Scale(low, high, plot, 5.dp.toPx())
        for (it in measure?.ticks(low, high) ?: listOf(1.0, 4.0, 7.0, 10.0)) grid(scale.y(it), outcome.short(it))
        for (it in compared.nights.sortedBy { it.more }) drawCircle(if (it.more) color else colors.soft.copy(alpha = .4f), 3.dp.toPx(), Offset(x(it), scale.y(it.value)))
        for (half in compared.halves) for (more in listOf(false, true)) {
            val middle = median(half.filter { it.more == more }.map { it.value }) ?: continue
            drawLine(if (more) colors.ink else colors.soft, Offset(x(half.first()), scale.y(middle)), Offset(x(half.last()), scale.y(middle)), 2.5.dp.toPx())
        }
        if (chosen != null) {
            cursor(x(chosen))
            end(Offset(x(chosen), scale.y(chosen.value)), colors.ink)
        }
        axis(listOf(0f to begin.format(DAY_MONTH), wide / 2 to begin.plusDays(Finding.DAYS / 2).format(DAY_MONTH), wide to "today"))
    }
    FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(6.dp)) {
        for ((name, it) in listOf(compared.moreName to color, compared.lessName to palette.soft.copy(alpha = .5f))) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(it)
            Soft(name, size = 13)
        }
    }
    Hairline(Modifier.padding(top = 12.dp))
    for ((name, it) in listOf("Older half", "Newer half").zip(compared.inHalves)) Count(name, it ?: "too few nights")
}

/** Which nights the answer rests on, and which were left out. */
@Composable
private fun Counts(data: Snapshot, finding: Finding, compared: Finding.Compared) = Card {
    Heading("What counts")
    val unusual = data.unusual(Finding.DAYS)
    Count(if (compared.clear == null) "Nights so far" else "Nights compared", "${compared.nights.size} of ${Finding.DAYS}")
    if (compared.otherDevice > 0) Count("From another device", "${compared.otherDevice}")
    if (unusual > 0) Count("Something unusual that night", "$unusual")
    if (compared.alone > 0) Count("Too few nights around it", "${compared.alone}")
    Count(if (finding.factor is Question || compared.outcome.rating != null) "No answer or no value" else "No value", "${Finding.DAYS - compared.nights.size - compared.otherDevice - compared.alone - unusual}")
    Soft("Each night is compared with the four weeks around it, so a slow change over the months is no difference. It shows as clear only if chance alone would hardly make it, and if both halves agree.", Modifier.padding(top = 12.dp), 13)
    val clear = finding.clear
    if (compared.clear == true) Soft((if (clear.size > 1) "${listed(clear.map { it.outcome.title })} go with the same days, so it is one finding, not ${clear.size}. " else "") + ALONG, Modifier.padding(top = 8.dp), 13)
}

@Composable
private fun Count(name: String, value: String) = Line(name, Modifier.padding(top = 10.dp)) { Label(value, 15, weight = FontWeight.SemiBold) }

/** A value that has moved over the months. */
@Composable
fun ChangeScreen(change: Change?, measure: Measure, onOpen: (Measure) -> Unit, onBack: () -> Unit) = Screen {
    PageTitle(measure.title, "Over the last months", onBack)
    if (change == null) return@Screen DashedCard { Label("No clear change", 17, weight = FontWeight.SemiBold) }
    Card {
        Label(change.difference, 30, Modifier.padding(bottom = 12.dp), FontWeight.SemiBold, palette.of(change.meaning))
        WeeksChart(change, 150.dp, true)
        FromTo(change)
    }
    Card {
        Heading("What counts")
        Count("Weeks with enough values", "${change.weeks.count { it.value != null }} of ${change.weeks.size}")
        Soft("The line is the middle of each week. The first four weeks are compared with the last four, and all weeks together have to go the same way. Only the newest device counts, because two never measure the same.", Modifier.padding(top = 12.dp), 13)
        Link("All values", { onOpen(measure) })
    }
}

/** The days of both sides as dots on one scale, with the middle value of each, and the ends of the scale. */
@Composable
fun Sides(first: Finding.Side, second: Finding.Side, color: Color, text: (Double) -> String) = Column {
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
            for (it in side.values) drawCircle(if (i == 0) color.copy(alpha = .6f) else colors.soft.copy(alpha = .4f), 3.dp.toPx(), Offset(x(it), plot / 2 + (random.nextFloat() - .5f) * 14.dp.toPx()))
            drawRoundRect(colors.ink, Offset(x(middle) - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), plot), CornerRadius(1.5.dp.toPx()))
        }
    }
    // The left end is the lowest day, which would be taken for 0 without a number.
    val ends = listOf(text(low), text(all.max()))
    Row(Modifier.fillMaxWidth().padding(top = 2.dp).clearAndSetSemantics { contentDescription = "Lowest ${ends.first()}, highest ${ends.last()}" }, Arrangement.SpaceBetween) {
        for (it in ends.distinct()) Soft(it, size = 13)
    }
}
