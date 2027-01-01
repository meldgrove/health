package io.github.meldgrove.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Measure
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

/** Something the person should know, with a [button] that leads to a [page]. */
class Notice(val text: String, val button: String, val page: String)

/** First the scores and vitals, then what the person has chosen. [now] can be a day after the values, until they are read again. */
@Composable
fun TodayScreen(data: Snapshot, app: HealthApp, now: LocalDateTime, notice: Notice?, onSettings: () -> Unit, onNotice: (String) -> Unit, onType: () -> Unit, onJournal: () -> Unit, onQuestions: () -> Unit, onOpen: (Measure) -> Unit) {
    val scroll = rememberScrollState()
    val page = remember { arrayOf(Rect.Zero) }
    val hides = app.journal.hides(now, app.answers, app.journalDone)
    val today = if (hides) now.toLocalDate() else data.today
    // The values begin at the top, not where the last question was.
    var hid by rememberSaveable { mutableStateOf(hides) }
    LaunchedEffect(hides) { if (hid != hides) scroll.scrollTo(0); hid = hides }
    Box(Modifier.onGloballyPositioned { page[0] = it.boundsInRoot() }) {
        Screen(scroll = scroll) {
            Title("Today", today.format(LONG_DAY)) {
                SettingsButton(onSettings)
            }
            if (notice != null) Card {
                Label(notice.text, 16)
                Button(notice.button, Modifier.padding(top = 12.dp)) { onNotice(notice.page) }
            }
            // A key, so that what was tapped on one day and not saved does not come along to the next.
            if (hides) return@Screen key(today) { CheckIn(app, today) }
            if (!data.empty) Scores(data, onOpen)
            JournalCard(app, data.today, onJournal, onQuestions)
            if (data.empty) return@Screen
            Missing(data)
            Overdue(data, app.asked, app.profile.sex, onType)
            Vitals(data, onOpen)
            YourTiles(data, app.tiles, app.zones, scroll, { page[0] }, app::arrange, onOpen)
        }
    }
}

/** What was there on most of the last days, but not today. */
@Composable
private fun Missing(data: Snapshot) {
    val missing = data.check.missing(DayCheck.MAIN)
    if (missing.isNotEmpty()) DashedCard {
        Label("Missing: ${listed(missing.map { it.inText })}", 16, weight = FontWeight.SemiBold)
        missing.mapNotNull { data.check.last(it)?.first }.maxOrNull()?.let {
            Soft("The newest is from ${it.format(DAY_MONTH)}. If you wore your device, sync it with its app first.", Modifier.padding(top = 4.dp))
        }
    }
}
