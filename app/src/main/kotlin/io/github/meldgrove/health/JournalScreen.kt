package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Answer
import io.github.meldgrove.health.core.Answers
import io.github.meldgrove.health.core.Disturbance
import io.github.meldgrove.health.core.Journal
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Question
import io.github.meldgrove.health.core.Rating
import io.github.meldgrove.health.core.Topic
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.unusual
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * What was tapped and is not saved yet, also for other days. Null takes an answer back.
 * A day in here is the one an answer is about.
 */
class Draft(private val changes: SnapshotStateMap<String, Double?>) {
    private fun key(metric: Metric, day: LocalDate) = "${metric.name} ${day.toEpochDay()}"

    fun answer(metric: Metric, day: LocalDate, saved: Answers): Double? = key(metric, day).let { if (it in changes) changes[it] else saved[metric]?.get(day) }

    fun set(metric: Metric, day: LocalDate, value: Double?) { changes[key(metric, day)] = value }

    /** What differs from what is saved. */
    fun changed(saved: Answers): Map<LocalDate, Map<Metric, Double?>> = changes.entries
        .map { (key, value) -> key.split(' ').let { (metric, day) -> Triple(LocalDate.ofEpochDay(day.toLong()), Metric.valueOf(metric), value) } }
        .filter { (day, metric, value) -> saved[metric]?.get(day) != value }
        .groupBy({ it.first }, { it.second to it.third }).mapValues { (_, all) -> all.toMap() }

    companion object {
        val SAVER = mapSaver<Draft>(
            save = { it.changes.toMap() },
            restore = { saved -> Draft(mutableStateMapOf<String, Double?>().apply { for ((key, value) in saved) put(key, value as Double?) }) },
        )
    }
}

@Composable
fun rememberDraft(): Draft = rememberSaveable(saver = Draft.SAVER) { Draft(mutableStateMapOf()) }

/** The answers of one [morning]: how it and its night were, and what the day before was like. [below] the morning is room for more. */
@Composable
fun JournalCards(app: HealthApp, morning: LocalDate, today: LocalDate, draft: Draft, below: @Composable () -> Unit = {}) {
    val saved = app.answers
    val before = morning.minusDays(1)
    Card {
        Heading(if (morning == today) "This morning" else "That morning")
        Soft(morning.format(LONG_DAY), Modifier.padding(top = 2.dp))
        for (rating in Rating.entries) {
            val chosen = draft.answer(rating.metric, morning, saved)
            Label(rating.question, 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
            Soft(rating.hint, size = 13)
            Column(Modifier.padding(top = 8.dp).selectableGroup(), Arrangement.spacedBy(6.dp)) {
                for (row in Rating.SCALE.chunked(5)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (it in row) Option(Answer(it.toDouble(), "$it"), chosen, rating.metric.title, Modifier.weight(1f)) { draft.set(rating.metric, morning, it) }
                }
            }
        }
        Label("Did something unusual disturb your night?", 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
        Soft("Choose the main reason. Comparisons leave such a night out, because the app can't see what was behind its values.", size = 13)
        val disturbed = draft.answer(Metric.UNUSUAL_NIGHT, morning, saved)
        FlowRow(Modifier.padding(top = 8.dp).selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            for (it in Disturbance.answers) Option(it, disturbed, Metric.UNUSUAL_NIGHT.title) { draft.set(Metric.UNUSUAL_NIGHT, morning, it) }
        }
        below()
    }
    val questions = app.journal.questions
    if (questions.isNotEmpty()) Card {
        Heading(if (before == today.minusDays(1)) "What was yesterday like?" else "What was the day before like?")
        Soft(before.format(LONG_DAY), Modifier.padding(top = 2.dp))
        for (question in questions) {
            val chosen = draft.answer(question.metric, before, saved)
            Label(question.title, 16, Modifier.padding(top = 18.dp).semantics { heading() }, FontWeight.SemiBold)
            if (question.hint.isNotEmpty()) Soft(question.hint, size = 13)
            FlowRow(Modifier.padding(top = 8.dp).selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                for (it in question.scale.answers) Option(it, chosen, question.title) { draft.set(question.metric, before, it) }
            }
        }
        val rest = questions.filter { it.none != null && draft.answer(it.metric, before, saved) == null }
        if (rest.size > 1) QuietButton("No to the other ${rest.size}", Modifier.padding(top = 18.dp)) { for (it in rest) draft.set(it.metric, before, it.none) }
    }
}

/** Tapped again, it takes the answer back. */
@Composable
private fun Option(answer: Answer, chosen: Double?, about: String, modifier: Modifier = Modifier, onChoose: (Double?) -> Unit) {
    val on = answer.value == chosen
    Box(
        modifier.clip(CircleShape).selectable(on, role = Role.RadioButton) { onChoose(if (on) null else answer.value) }.semantics { contentDescription = "$about: ${answer.text}" },
        propagateMinConstraints = true,
    ) { Chip(answer.text, on, Modifier.widthIn(min = 48.dp)) }
}

/** The last mornings up to the [newest], to answer or correct them. */
@Composable
fun JournalTab(app: HealthApp, newest: LocalDate, onOpen: (LocalDate) -> Unit, onChoose: () -> Unit, onSettings: () -> Unit) = Screen {
    val journal = app.journal
    Title("Journal", "Your mornings") { SettingsButton(onSettings) }
    if (journal.on != true) Card {
        Label(if (journal.on == null) "Keep a journal?" else "The journal is off", 16, weight = FontWeight.SemiBold)
        Soft("Each morning: how you feel and slept, and a few questions about the day before, such as alcohol, late meals or stress.", Modifier.padding(top = 2.dp))
        Button("Choose questions", Modifier.padding(top = 12.dp), onClick = onChoose)
    }
    // Answers stay when the journal is turned off, and can still be corrected.
    if (journal.on != true && app.answers.values.all { it.isEmpty() }) return@Screen
    Card {
        for (ago in 0L until SHOWN) {
            val morning = newest.minusDays(ago)
            if (ago > 0) Hairline()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(morning) }.heightIn(min = 56.dp).padding(vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                val feeling = app.answers[Metric.FEELING]?.get(morning)
                val about = Question.entries.count { app.answers[it.metric]?.containsKey(morning.minusDays(1)) == true }
                Column(Modifier.weight(1f)) {
                    Label(morning.format(LONG_DAY), 16, weight = FontWeight.Medium)
                    val answered = Journal.MORNING.any { app.answers[it]?.containsKey(morning) == true }
                    Soft(
                        when {
                            !answered && about == 0 -> "Not answered"
                            about == 0 -> "Nothing about the day before"
                            else -> "$about ${if (about == 1) "answer" else "answers"} about the day before"
                        },
                        size = 13,
                    )
                    if (morning in app.answers.unusual) Soft("Unusual night", size = 13)
                }
                if (feeling != null) Label("${number(feeling)} of 10", 16, weight = FontWeight.SemiBold)
                Icon(Sign.NEXT, size = 18.dp)
            }
        }
    }
    if (journal.on == true) Way("Journal questions", "${journal.asked.size} chosen", onChoose)
}

/** Two weeks. Further back nobody remembers. */
private const val SHOWN = 14L

/** The page for one morning, also for corrections. */
@Composable
fun JournalScreen(app: HealthApp, today: LocalDate, start: LocalDate, onChoose: () -> Unit, onDone: () -> Unit) {
    // The day itself, so that it stays the same after midnight.
    var on by rememberSaveable { mutableLongStateOf(start.toEpochDay()) }
    val morning = LocalDate.ofEpochDay(on)
    val draft = rememberDraft()
    val changed = draft.changed(app.answers)
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Box(Modifier.weight(1f)) {
            Screen {
                PageTitle("Journal", "Leave out what you don't remember", onDone)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    IconButton(Sign.BACK, "Day before") { on-- }
                    Label(if (morning == today) "Today" else morning.format(LONG_DAY), 15, Modifier.weight(1f), FontWeight.SemiBold, align = TextAlign.Center)
                    IconButton(Sign.NEXT, "Next day", enabled = morning < Journal.morning(LocalDateTime.now())) { on++ }
                }
                JournalCards(app, morning, today, draft)
                Note("Tap an answer again to take it back.")
                Link("Choose questions", onChoose)
            }
        }
        Hairline()
        Button("Save", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), enabled = changed.isNotEmpty()) { app.answer(changed); onDone() }
    }
}

/** What is asked, and whether at all. [onToday]: after the journal was turned on or off. */
@Composable
fun QuestionsScreen(app: HealthApp, onBack: () -> Unit, onToday: () -> Unit) {
    val journal = app.journal
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            Screen {
                PageTitle("Journal questions", "${journal.asked.size} of ${Question.entries.size} chosen", onBack)
                Note("Each morning Today asks how you feel, how you slept and how ready you are, and these questions about the day before. About five are easy to keep up. When you remove one, its answers stay.")
                for (topic in Topic.entries) Card {
                    Heading(topic.title)
                    FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                        for (it in Question.entries.filter { it.topic == topic }) {
                            val on = it in journal.asked
                            Box(Modifier.clip(CircleShape).toggleable(on, role = Role.Checkbox) { _ -> app.set(journal.copy(asked = if (on) journal.asked - it else journal.asked + it)) }) { Chip(it.title, on) }
                        }
                    }
                }
                Note(
                    if (app.sync.state == null) "Your answers are only on this phone and are deleted with the app. To keep a copy, turn on the encrypted copy in the settings."
                    else "Your answers are part of the encrypted copy. On your own server they are not encrypted.",
                )
                if (journal.on == true) QuietButton("Turn the journal off") { app.set(journal.copy(on = false)); onToday() }
            }
        }
        if (journal.on != true) {
            Hairline()
            Button("Start the journal", Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { app.set(journal.copy(on = true)); onToday() }
        }
    }
}

/** On Today, in place of its values: they would change how somebody thinks they feel. */
@Composable
fun CheckIn(app: HealthApp, today: LocalDate) {
    val draft = rememberDraft()
    fun done() {
        app.finishJournal(today)
        val changed = draft.changed(app.answers)
        if (changed.isNotEmpty()) app.answer(changed)
    }
    JournalCards(app, today, today, draft) {
        Soft("Your values show after you save or skip, so that they don't change your answer.", Modifier.padding(top = 12.dp), 13)
        // What has been answered already is kept.
        Link("Skip and answer later", ::done)
    }
    val open = Journal.MORNING.count { draft.answer(it, today, app.answers) == null }
    Button(if (open == 0) "Save" else "This morning: $open open", enabled = open == 0, onClick = ::done)
}

/** On Today, above its values: the offer to begin, or what is still open. */
@Composable
fun JournalCard(app: HealthApp, today: LocalDate, onAnswer: () -> Unit, onChoose: () -> Unit) {
    val journal = app.journal
    if (journal.on == null) Card {
        Label("Keep a journal?", 16, weight = FontWeight.SemiBold)
        Soft("Each morning: how you feel and slept, and a few questions about the day before, such as alcohol, late meals or stress.", Modifier.padding(top = 2.dp))
        Button("Choose questions", Modifier.padding(top = 12.dp), onClick = onChoose)
        QuietButton("No, thanks", Modifier.padding(top = 8.dp)) { app.set(journal.copy(on = false)) }
    }
    if (journal.on != true || Journal.morning(LocalDateTime.now()) != today) return
    val open = journal.open(today, app.answers)
    if (open.isNotEmpty()) Card {
        Label("Journal: ${open.size} open", 16, weight = FontWeight.SemiBold)
        Soft(open.joinToString { it.title })
        Button("Answer", Modifier.padding(top = 12.dp), onClick = onAnswer)
    }
}
