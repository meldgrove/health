package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.headline
import io.github.meldgrove.health.core.listed
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

val LONG_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** The clock at a time, by default where the phone is now. */
fun clock(time: Long, offset: Int? = null): String = CLOCK.format(
    Instant.ofEpochMilli(time).atZone(offset?.let(ZoneOffset::ofTotalSeconds) ?: ZoneId.systemDefault()),
)

/** First what differs from usual, then what the person has chosen. [now] can be a day after the values, until they are read again. */
@Composable
fun TodayScreen(data: Snapshot, app: HealthApp, now: LocalDateTime, notice: String?, onSources: () -> Unit, onAll: () -> Unit, onType: () -> Unit, onJournal: () -> Unit, onQuestions: () -> Unit, onOpen: (Measure) -> Unit) {
    val scroll = rememberScrollState()
    val page = remember { arrayOf(Rect.Zero) }
    val hides = app.journal.hides(now, app.answers, app.journalDone)
    val today = if (hides) now.toLocalDate() else data.today
    // The values begin at the top, not where the last question was.
    var hid by rememberSaveable { mutableStateOf(hides) }
    LaunchedEffect(hides) { if (hid != hides) scroll.scrollTo(0); hid = hides }
    Box(Modifier.onGloballyPositioned { page[0] = it.boundsInRoot() }) {
        Screen(scroll = scroll) {
            Title(if (data.empty || hides) "Today" else data.check.headline(), today.format(LONG_DAY)) {
                IconButton(Sign.PLUS, "Add measurement", Modifier.background(palette.card, CircleShape), onClick = onType)
            }
            if (notice != null) Card {
                Label(notice, 16)
                Button(if (data.empty) "Choose sources" else "Open sources", Modifier.padding(top = 12.dp), onClick = onSources)
            }
            // A key, so that what was tapped on one day and not saved does not come along to the next.
            if (hides) return@Screen key(today) { CheckIn(app, today) }
            JournalCard(app, data.today, onJournal, onQuestions)
            if (data.empty) return@Screen JournalWay(app, onJournal, onQuestions)
            Overdue(data, app.asked, onType)
            Differs(data, onOpen)
            YourTiles(data, app.tiles, app.zones, scroll, { page[0] }, app::arrange, onOpen)
            Way("All data", "${data.shown(Measure.entries).size} values", onAll)
            JournalWay(app, onJournal, onQuestions)
        }
    }
}

@Composable
private fun JournalWay(app: HealthApp, onJournal: () -> Unit, onQuestions: () -> Unit) =
    if (app.journal.on == true) Way("Journal", "", onJournal) else Way("Journal", "Off", onQuestions)

/** Leads to another page. */
@Composable
private fun Way(title: String, right: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(palette.band).clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Label(title, 16, Modifier.weight(1f), FontWeight.SemiBold)
    if (right.isNotEmpty()) Soft(right)
    Icon(Sign.NEXT, size = 18.dp)
}

@Composable
private fun Differs(data: Snapshot, onOpen: (Measure) -> Unit) {
    val differs = data.check.differs(DayCheck.MAIN)
    val same = data.check.same(DayCheck.MAIN)
    val missing = data.check.missing(DayCheck.MAIN)
    differs.firstOrNull()?.let { measure ->
        Card(onClick = { onOpen(measure) }) {
            Name(measure)
            Value(measure.text(data.check.value(measure)!!), Modifier.padding(top = 8.dp), 50)
            Label(data.word(measure)!!, 15, weight = FontWeight.SemiBold, color = palette.of(measure, data.check.state(measure)))
            Soft(data.usually(measure), Modifier.padding(top = 1.dp, bottom = 12.dp))
            if (measure == Measure.STEPS) StepsChart(data, 104.dp, null)
            else TrendChart(remember(data) { data.trend(measure, Period.MONTH) }, measure, 104.dp, null)
        }
    }
    if (differs.size > 1) Grid(differs.drop(1).map { false }) {
        for (measure in differs.drop(1)) Card(onClick = { onOpen(measure) }) {
            Name(measure)
            val value = data.check.value(measure)!!
            Value(measure.text(value), Modifier.padding(top = 8.dp), 34)
            Label(data.word(measure)!!, 14, weight = FontWeight.SemiBold, color = palette.of(measure, data.check.state(measure)))
            Spacer(Modifier.weight(1f).heightIn(min = 10.dp))
            // The day is not over, so its steps have no place beside whole days.
            if (measure == Measure.STEPS) Meter(measure, value, data.check.usual(measure)!!)
            else Spark(remember(data) { data.trend(measure, Period.MONTH).lastDays(14) }, data.check.usual(measure), measure, Modifier.fillMaxWidth().height(40.dp))
            Soft(data.usually(measure), Modifier.padding(top = 4.dp), 13)
        }
    }
    if (differs.isEmpty() && same.isNotEmpty()) Card {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(palette.steps.copy(alpha = .14f)), Alignment.Center) { Icon(Sign.CHECK, palette.steps, 22.dp) }
            Column {
                Label(if (same.size == 1) "${same.single().title} is in your usual range" else "${same.size} values are in your usual range", 16, weight = FontWeight.SemiBold)
                Soft("Compared with the last 60 days")
            }
        }
    }
    if (differs.isEmpty() && same.isEmpty() && missing.isEmpty()) Card {
        Label("What is usual shows after 7 days", 16, weight = FontWeight.SemiBold)
        Soft("Health compares each value of today with your own last 60 days.")
    }
    if (missing.isNotEmpty()) DashedCard {
        Label("Missing: ${listed(missing.map { it.inText })}", 16, weight = FontWeight.SemiBold)
        missing.mapNotNull { data.check.last(it)?.first }.maxOrNull()?.let {
            Soft("The newest is from ${it.format(DAY_MONTH)}. If you wore your device, sync it with its app first.", Modifier.padding(top = 4.dp))
        }
    }
}
