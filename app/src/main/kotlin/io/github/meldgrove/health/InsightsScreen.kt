package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Change
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Outcome
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.UsualNight
import io.github.meldgrove.health.core.listed
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

const val ALONG = "These values go along with each other. That does not show that one causes the other."

private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

/** So many findings stand on the page before somebody asks for the others. */
private const val SHOWN = 5

/** What goes along with what, the largest differences first. It never says why. */
@Composable
fun InsightsScreen(
    data: Snapshot, insights: Insights?, journal: Boolean, onFinding: (Finding, Outcome) -> Unit, onChange: (Change) -> Unit, onSideBySide: () -> Unit, kept: Int, onAsk: () -> Unit, onJournal: () -> Unit, onSettings: () -> Unit,
) = Screen {
    Title("Insights", "What goes along with what") { SettingsButton(onSettings) }
    if (insights == null) return@Screen Note("Comparing your nights …")
    var all by rememberSaveable { mutableStateOf(false) }
    val clear = insights.clear
    for (it in if (all) clear else clear.take(SHOWN)) FindingCard(it) { onFinding(it, it.clear.first().outcome) }
    if (!all && clear.size > SHOWN) TextButton("Show ${clear.size - SHOWN} more") { all = true }
    for (changes in insights.changes.groupBy { it.since.month }.values) ChangeCard(changes, onChange)
    if (clear.isNotEmpty()) Note(ALONG)
    if (clear.isEmpty() && insights.changes.isEmpty()) FirstWeeks(data, insights, journal, onFinding, onJournal)
    Comparisons(insights.findings, onFinding)
    Way("Side by side", "Several values on the same days", onSideBySide)
    if (insights.findings.isNotEmpty()) Way("Ask a question", if (kept == 0) "Is a value different after something?" else "$kept kept", onAsk)
}

/** What somebody did or what happened is the title. Below it is each value that clearly differs. */
@Composable
private fun FindingCard(finding: Finding, onClick: () -> Unit) = Card(onClick = onClick) {
    CardTitle(finding.factor.after)
    finding.detail?.let { Soft(it) }
    for (it in finding.clear) {
        Difference(it.outcome.title, it.difference, palette.of(it.meaning))
        Shift(it)
    }
}

@Composable
private fun CardTitle(text: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Label(text, 21, Modifier.weight(1f), FontWeight.SemiBold)
    Icon(Sign.NEXT, size = 18.dp)
}

@Composable
private fun Difference(name: String, difference: String, color: Color) =
    Line(name, Modifier.padding(top = 12.dp)) { Label(difference, 17, weight = FontWeight.SemiBold, color = color) }

/** A finding in one line, for the page of its value. */
@Composable
fun FindingLine(finding: Finding, compared: Finding.Compared, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Line(finding.factor.after, Modifier.weight(1f)) { Label(compared.difference, 15, weight = FontWeight.SemiBold, color = palette.of(compared.meaning)) }
    Icon(Sign.NEXT, size = 16.dp)
}

/** From the middle of the other nights, in grey, to the middle of these. The track is as long as most nights differ. */
@Composable
private fun Shift(compared: Finding.Compared) = SideBySideText {
    val outcome = compared.outcome
    val more = compared.more.middle!!
    val less = compared.less.middle!!
    val color = palette.of(compared.meaning)
    fun text(value: Double) = if (outcome.measure == Measure.SLEEP) outcome.text(value) else outcome.short(value)
    val (low, high) = remember(compared) {
        val sorted = compared.nights.map { it.value }.sorted()
        minOf(sorted[sorted.lastIndex / 20], more, less) to maxOf(sorted[sorted.lastIndex * 19 / 20], more, less)
    }
    Column(Modifier.padding(top = 6.dp)) {
        Chart("${outcome.text(more)}, otherwise ${outcome.text(less)}", 16.dp, null) {
            val edge = 8.dp.toPx()
            fun at(value: Double) = Offset(edge + (wide - 2 * edge) * ((value - low) / (high - low)).toFloat(), plot / 2)
            val thick = 6.dp.toPx()
            bar(0f, (plot - thick) / 2, wide, thick, colors.band)
            bar(minOf(at(more).x, at(less).x), (plot - thick) / 2, abs(at(more).x - at(less).x), thick, color.copy(alpha = .4f))
            dot(at(less), colors.soft, 5.dp)
            dot(at(more), color, 6.5.dp)
            val sides = listOf(at(less).x to "${text(less)} otherwise", at(more).x to text(more)).sortedBy { it.first }
            apart(sides[0], sides[1], text(more))
        }
    }
}

/** What has moved over the months, for all values since the same one. */
@Composable
private fun ChangeCard(changes: List<Change>, onChange: (Change) -> Unit) = Card(onClick = if (changes.size == 1) ({ onChange(changes.single()) }) else null) {
    val since = "Since ${changes.first().since.format(MONTH)}"
    if (changes.size == 1) CardTitle(since) else Label(since, 21, weight = FontWeight.SemiBold)
    for (it in changes) Column(if (changes.size == 1) Modifier else Modifier.clickable(role = Role.Button) { onChange(it) }) {
        Difference(it.measure.title, it.difference, palette.of(it.meaning))
        WeeksChart(it, 56.dp, false)
        FromTo(it)
    }
}

@Composable
fun FromTo(change: Change) = Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
    Soft("${change.since.format(MONTH)}: ${change.measure.text(change.before)}", size = 13)
    Label("now: ${change.measure.text(change.now)}", 13, weight = FontWeight.SemiBold)
}

/** The narrowest name of a row, and the widest column beside it. */
private val NAME = 96.dp
private val COLUMN = 56.dp
private val NARROW = 46.dp

/** Every factor with every value, and what came out of it, also where that is nothing. */
@Composable
private fun Comparisons(findings: List<Finding>, onFinding: (Finding, Outcome) -> Unit) {
    val outcomes = Outcome.entries.filter { outcome -> findings.any { it[outcome]?.nights?.isNotEmpty() == true } }
    val (rows, same) = findings.partition { it.compared.isNotEmpty() }
    // A table in which everything waits says nothing. Until then there is [FirstWeeks].
    if (rows.none { row -> row.compared.any { it.clear != null } }) return
    val sorted = remember(findings) { rows.sortedWith(compareByDescending<Finding> { it.strength }.thenByDescending { row -> row.compared.count { it.clear != null } }.thenByDescending { row -> row.compared.maxOf { it.smaller } }) }
    Card {
        Heading("All comparisons")
        SideBySideText {
            BoxWithConstraints(Modifier.padding(top = 10.dp)) {
                val larger = LocalDensity.current.fontScale.coerceAtLeast(1f)
                var rated by rememberSaveable { mutableStateOf(false) }
                val (ratings, measured) = outcomes.partition { it.rating != null }
                val split = ratings.isNotEmpty() && measured.isNotEmpty() && maxWidth < (NAME + NARROW * outcomes.size) * larger
                val shown = if (!split) outcomes else if (rated) ratings else measured
                val wide = minOf(COLUMN * larger, (maxWidth - NAME) / shown.size)
                Column {
                    if (split) Switch(listOf(false to "Measured", true to "Your ratings"), rated) { rated = it }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(1f))
                        for (it in shown) Column(Modifier.width(wide), horizontalAlignment = Alignment.CenterHorizontally) {
                            Label(it.short, 12, weight = FontWeight.Medium, align = TextAlign.Center)
                            Soft(it.unit, size = 12)
                        }
                    }
                    for (row in sorted) {
                        Hairline()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Label(row.factor.title, 14, Modifier.weight(1f).padding(end = 6.dp, top = 4.dp, bottom = 4.dp))
                            for (outcome in shown) Cell(row, outcome, wide) { onFinding(row, outcome) }
                        }
                    }
                }
            }
        }
        Hairline()
        Legend()
        if (same.isNotEmpty()) Soft("The same every day, so there is nothing to compare: ${listed(same.map { it.factor.title })}.", Modifier.padding(top = 10.dp), 13)
    }
}

@Composable
private fun Cell(finding: Finding, outcome: Outcome, width: Dp, onClick: () -> Unit) {
    val compared = finding[outcome] ?: return Box(Modifier.width(width))
    val said = "${outcome.title} ${finding.factor.after.replaceFirstChar(Char::lowercase)}: " + when (compared.clear) {
        true -> compared.difference
        false -> "no clear difference"
        null -> "not enough nights yet"
    }
    Box(
        Modifier.width(width).heightIn(min = 46.dp).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics {
            contentDescription = said
            role = Role.Button
            onClick { onClick(); true }
        },
        Alignment.Center,
    ) {
        when (compared.clear) {
            // The larger the circle, the less the two kinds of nights overlap.
            true -> (28.dp + 12.dp * compared.strength.toFloat()).let { size ->
                Box(Modifier.sizeIn(size, size).clip(CircleShape).background(palette.of(compared.meaning)).padding(horizontal = 4.dp), Alignment.Center) {
                    Label(outcome.signed(compared.more.middle!!, compared.less.middle!!), 12, weight = FontWeight.SemiBold, color = palette.card)
                }
            }
            false -> Same()
            null -> Waiting()
        }
    }
}

@Composable
private fun Same() = Box(Modifier.size(7.dp).clip(CircleShape).background(palette.soft))

@Composable
private fun Waiting() {
    val color = palette.soft
    Box(Modifier.size(12.dp).drawBehind { drawCircle(color, size.width / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 2.dp.toPx())))) })
}

@Composable
private fun Legend() = FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(6.dp)) {
    @Composable
    fun part(text: String, sign: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        sign()
        Soft(text, size = 13)
    }
    part("clear difference") {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { for (it in listOf(palette.warn, palette.good)) Box(Modifier.size(12.dp).clip(CircleShape).background(it)) }
    }
    part("no clear difference") { Same() }
    part("still collecting") { Waiting() }
}

/** Until something is clear: what is usual for the person, and what can be compared next. */
@Composable
private fun FirstWeeks(data: Snapshot, insights: Insights, journal: Boolean, onFinding: (Finding, Outcome) -> Unit, onJournal: () -> Unit) {
    val night = remember(data) { UsualNight.of(data.values, data.today) }
    if (night == null) DashedCard {
        Label("Your first findings need some weeks", 17, weight = FontWeight.SemiBold)
        Soft("What is usual for you shows after ${Usual.ENOUGH} nights. The first comparison needs ${Finding.ENOUGH} nights of each kind, such as with and without alcohol.", Modifier.padding(top = 4.dp))
    } else NightsCard(data, 14, "Your usual night") {
        Line("Asleep ${Measure.FELL_ASLEEP.text(night.from)} to ${Measure.WOKE_UP.text(night.to)}", Modifier.padding(top = 4.dp, bottom = 2.dp)) {
            Label(Measure.SLEEP.text(night.asleep), 17, weight = FontWeight.SemiBold)
        }
    }
    val usual = listOf(Measure.RESTING, Measure.HRV, Measure.FELL_ASLEEP).mapNotNull { measure -> data.check.usual(measure)?.let { measure to it } }
    if (usual.isNotEmpty()) Card {
        Heading("Usual for you")
        for ((measure, range) in usual) Line(measure.title, Modifier.padding(top = 12.dp)) {
            val ends = listOf(measure.short(range.low), measure.text(range.high))
            Label(if (measure.short(range.high) == ends[0]) ends[1] else ends.joinToString(" to "), 16, weight = FontWeight.SemiBold)
        }
        Soft("About 7 of 10 nights are in these ranges.", Modifier.padding(top = 10.dp), 13)
    }
    if (insights.findings.any { finding -> finding.compared.any { it.clear == false } }) Card {
        Heading("Nothing clear so far")
        Soft("No difference is large enough to tell it from chance. Small ones can still be there.", Modifier.padding(top = 4.dp))
    }
    val next = remember(insights) { Finding.next(insights.findings).filter { (_, it) -> it.nights.isNotEmpty() }.take(2) }
    if (next.isNotEmpty() || !journal) Card {
        Heading(if (next.isEmpty()) "More to compare" else "Next answers")
        for ((finding, it) in next) Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onFinding(finding, it.outcome) }.padding(top = 12.dp)) {
            Label(finding.factor.title, 15, weight = FontWeight.SemiBold)
            Needed(it)
        }
        if (!journal) {
            Soft("The journal adds what no device knows, such as alcohol or stress.", Modifier.padding(top = 12.dp))
            Link("Turn on the journal", onJournal)
        }
    }
}

/** How many nights of each kind are there, of those a comparison needs. */
@Composable
fun Needed(compared: Finding.Compared) {
    for (side in listOf(compared.more, compared.less)) {
        val there = side.values.size
        Line(side.name, Modifier.padding(top = 8.dp, bottom = 4.dp), 14) { Soft(if (there < Finding.ENOUGH) "$there of ${Finding.ENOUGH} nights" else "enough nights") }
        Progress(there / Finding.ENOUGH.toFloat(), palette.soft)
    }
    if (compared.smaller >= Finding.ENOUGH) Soft("It also needs ${Finding.ENOUGH_IN_HALF} nights of each kind in the older and in the newer half.", Modifier.padding(top = 8.dp), 13)
}
