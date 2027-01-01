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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Circumstance
import io.github.meldgrove.health.core.Factor
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Kept
import io.github.meldgrove.health.core.Outcome

private fun about(factor: Factor, outcome: Outcome) = "${outcome.title} ${factor.after.replaceFirstChar(Char::lowercase)}"

/** Looks one comparison up by its two sides, and keeps it. It makes no comparison of its own, or asking often would find something by chance. */
@Composable
fun AskScreen(findings: List<Finding>, kept: Kept, onKeep: (Kept) -> Unit, onOpen: (Finding, Outcome) -> Unit, onQuestions: () -> Unit, onBack: () -> Unit) = Screen {
    PageTitle("Ask a question", "", onBack)
    if (findings.isEmpty()) return@Screen DashedCard { Label("Nothing to compare yet", 17, weight = FontWeight.SemiBold) }
    if (kept.all.isNotEmpty()) Card {
        Heading("Kept", Modifier.padding(bottom = 4.dp))
        for ((factor, outcome) in kept.all) {
            val finding = findings.find { it.factor == factor }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clickable(finding != null, role = Role.Button) { finding?.let { onOpen(it, outcome) } }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Soft(about(factor, outcome))
                        Answer(finding, outcome, 16)
                    }
                    if (finding != null) Icon(Sign.NEXT, size = 16.dp)
                }
                // Also when its answers are gone and there is nothing left to open.
                IconButton(Sign.CLOSE, "Remove: ${about(factor, outcome)}") { onKeep(kept.remove(factor to outcome)) }
            }
        }
    }
    var of by rememberSaveable { mutableStateOf(Outcome.RESTING) }
    var after by rememberSaveable { mutableStateOf(findings.first().factor.name) }
    val finding = findings.find { it.factor.name == after } ?: findings.first()
    Card {
        Heading("Is this different")
        Choices(Outcome.entries.map { it to it.title }, of) { of = it }
        Heading("after this?", Modifier.padding(top = 16.dp))
        val (devices, journal) = findings.map { it.factor }.partition { it is Circumstance }
        if (journal.isNotEmpty()) {
            Soft("Your answers", Modifier.padding(top = 8.dp), 13)
            Choices(journal.map { it to it.title }, finding.factor) { after = it.name }
        }
        Soft("What your devices tell", Modifier.padding(top = 8.dp), 13)
        Choices(devices.map { it to it.title }, finding.factor) { after = it.name }
        Link("Choose what the journal asks", onQuestions)
    }
    val compared = finding[of]
    val question = finding.factor to of
    Card {
        Soft(about(finding.factor, of))
        Answer(finding, of, 24)
        if (compared?.clear != null) Sides(compared.more, compared.less, of.measure?.let(palette::of) ?: palette.ink, of::text) else if (compared != null) Needed(compared)
        if (compared != null) {
            Link("The nights behind it") { onOpen(finding, of) }
            if (question in kept) QuietButton("Kept. Remove it") { onKeep(kept.remove(question)) } else Button("Keep this question") { onKeep(kept.add(question)) }
        }
    }
}

@Composable
private fun Answer(finding: Finding?, outcome: Outcome, size: Int) {
    val compared = finding?.get(outcome)
    Label(
        when {
            finding == null -> "No answers any more"
            finding.compared.isEmpty() -> "The same every day, so there is nothing to compare"
            compared == null -> "Both are about how long you slept"
            compared.clear == true -> compared.difference
            compared.clear == false -> "No clear difference"
            else -> "Not enough nights yet"
        },
        size, weight = FontWeight.SemiBold, color = if (compared?.clear == true) palette.of(compared.meaning) else palette.ink,
    )
}

@Composable
private fun <T> Choices(all: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = FlowRow(Modifier.padding(top = 8.dp).selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
    for ((it, title) in all) Box(Modifier.clip(CircleShape).selectable(it == chosen, role = Role.RadioButton) { onChoose(it) }) { Chip(title, it == chosen) }
}
