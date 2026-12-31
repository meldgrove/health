package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Sheet
import io.github.meldgrove.health.core.SleepParts
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.records
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val MOMENT = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
private val OLD_MOMENT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

private fun moment(time: Long): String =
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).let { (if (it.year == LocalDate.now().year) MOMENT else OLD_MOMENT).format(it) }

private class Line(val title: String, val delivered: List<Delivered>, val state: String?)

/** Not a data class: the same link opened again is a new question, and the page scrolls to it. */
class Offer(val mailbox: Mailbox)

/** Where the data comes from, what is allowed, and what went wrong. */
@Composable
fun SourcesScreen(
    app: HealthApp, sourceName: (String) -> String, onAllowHealthConnect: () -> Unit, onAllowOpenScale: () -> Unit, onAllowNetwork: () -> Unit, onAllowBackground: () -> Unit,
    offered: Offer?, pasteProblem: String?, onPaste: () -> Unit, onAnswer: (Boolean) -> Unit, onBack: () -> Unit,
) = Screen(offered) {
    val change by app.changes.collectAsState()
    Title("Sources") { TextButton("Done", onBack) }
    if (offered != null) Card {
        Label("Send your health data to ${offered.mailbox.host}?", 18, weight = FontWeight.SemiBold)
        Label("Everything stored in this app and everything new goes there, encrypted. Whoever made the link can read it.", 16, Modifier.padding(top = 6.dp))
        Label("Only agree if you made the link yourself on your own server.", 16, Modifier.padding(top = 6.dp), FontWeight.SemiBold)
        Button("Send my data there", Modifier.padding(top = 12.dp)) { onAnswer(true) }
        QuietButton("Cancel", Modifier.padding(top = 8.dp)) { onAnswer(false) }
    }

    Heading("Health Connect")
    val types = HealthConnect.Type.entries
    val missing = types.filter { !app.healthConnect.allowed(it.permission) }
    val history = app.healthConnect.allowed(HealthConnect.HISTORY)
    Card {
        when {
            !app.healthConnect.available -> Label("This phone has no Health Connect.", 16)
            missing.size == types.size -> Label("Gadgetbridge and other apps pass on their data through Health Connect, which is part of Android. Allow the types this app may read.", 16)
            missing.isNotEmpty() -> Label("Not allowed: ${names(missing)}.", 16)
            !history -> Label("Only the last 30 days are allowed.", 16)
            else -> Label("Everything is allowed, past data too.", 16)
        }
        if (app.healthConnect.available && (missing.isNotEmpty() || !history)) {
            Soft("Android then asks for access to past data on a second page. Turn it on there too.", Modifier.padding(top = 4.dp))
            Button("Allow access", Modifier.padding(top = 12.dp), onClick = onAllowHealthConnect)
        }
    }

    Heading("openScale")
    Card {
        when {
            !app.openScale.installed -> Label("Not installed. openScale reads many Bluetooth scales, and this app takes weight, body fat and muscle from it.", 16)
            !app.openScale.allowed -> {
                Label("Allow this app to read weight, body fat and muscle from openScale.", 16)
                Button("Allow access to openScale", Modifier.padding(top = 12.dp), onClick = onAllowOpenScale)
            }
            app.openScale.people.isEmpty() -> Label("Allowed, but openScale has no person yet.", 16)
            app.openScale.people.size == 1 -> Label("Reads the measurements of ${app.openScale.people.single().name}.", 16)
            else -> {
                Label("Whose measurements?", 16)
                for ((id, name) in app.openScale.people) Row(
                    Modifier.fillMaxWidth().selectable(id == app.openScale.person, enabled = !app.reading, role = Role.RadioButton) { app.openScale.person = id; app.read() }.padding(vertical = 13.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Label(name, 16, Modifier.weight(1f), if (id == app.openScale.person) FontWeight.SemiBold else FontWeight.Normal)
                    if (id == app.openScale.person) Label("Chosen", 14)
                }
            }
        }
    }

    Heading("What has arrived")
    val lines by produceState(emptyList<Line>(), change) { value = withContext(Dispatchers.IO) { lines(app) } }
    if (lines.isEmpty()) Card { Label(NOTHING, 16, color = palette.soft) } else Card {
        lines.forEachIndexed { i, line ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                Label(line.title, 15, Modifier.weight(1f))
                Column(Modifier.weight(1.7f)) {
                    for (it in line.delivered) {
                        Label(atStart(sourceName(it.source)), 15)
                        Soft("${records(it.count)}, newest ${moment(it.newest)}", size = 13)
                    }
                    if (line.state != null) Label(line.state, 14, color = if (line.title == NOTHING) palette.soft else palette.warn)
                }
            }
        }
    }
    Button(if (app.reading) "Reading …" else "Read again", enabled = !app.reading, onClick = app::read)

    val order = app.snapshot?.order
    val choices by produceState(emptyList<Choice>(), order) { value = if (order == null) emptyList() else withContext(Dispatchers.IO) { choices(app.store, order) } }
    if (choices.isNotEmpty()) FirstSource(choices, app, sourceName)

    Heading("Encrypted copy")
    val sync = remember(change) { app.sync.state }
    Card {
        if (sync == null) {
            Label("Off. The data exists only on this phone.", 16)
            Soft("With a server of your own, the app can keep a copy there. Scan the code your server shows with the camera, or copy its link and paste it here.", Modifier.padding(top = 4.dp))
            QuietButton("Paste link", Modifier.padding(top = 12.dp), onPaste)
            if (pasteProblem != null) Label(pasteProblem, 14, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = palette.warn)
        } else {
            Label("On, through ${sync.host}", 16)
            sync.error?.let { Label(it, 14, Modifier.padding(top = 4.dp), color = palette.warn) }
            Soft(
                when {
                    sync.sentAt == null -> "Not everything is sent yet."
                    sync.error != null -> "Everything up to ${moment(sync.sentAt)} was sent."
                    else -> "Everything sent, last checked ${moment(sync.sentAt)}."
                },
                Modifier.padding(top = 4.dp),
            )
            Soft(if (sync.fetchedAt == null) "Your server has not fetched anything yet." else "Your server last looked ${moment(sync.fetchedAt)}.")
            if (!app.sync.networkAllowed) Button("Allow network", Modifier.padding(top = 12.dp), onClick = onAllowNetwork)
            if (!app.healthConnect.allowed(HealthConnect.BACKGROUND)) {
                Soft("The app reads Health Connect only while it is open. Allow the background to send new data every hour.", Modifier.padding(top = 8.dp))
                Button("Allow in the background", Modifier.padding(top = 12.dp), onClick = onAllowBackground)
            }
            QuietButton("Turn off", Modifier.padding(top = 12.dp), app::turnSyncOff)
        }
    }

    Heading("Scores and heart rate zones")
    Card {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Label("Sleep you need", 16, Modifier.weight(1f))
            RoundButton("−", "Less", app.sleepNeed > SleepParts.NEEDS.first) { app.needSleep(app.sleepNeed - 15 * MINUTE) }
            Label("%d:%02d".format(Locale.ENGLISH, app.sleepNeed / HOUR, app.sleepNeed % HOUR / MINUTE), 18, Modifier.width(52.dp), FontWeight.SemiBold, align = TextAlign.Center)
            RoundButton("+", "More", app.sleepNeed < SleepParts.NEEDS.last) { app.needSleep(app.sleepNeed + 15 * MINUTE) }
        }
        Soft("Hours in a night when the ones before were long enough. Counts for the sleep score.", Modifier.padding(top = 4.dp))
    }
    Card {
        key(app.zones) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Label("Highest heart rate", 16, Modifier.weight(1f))
                RoundButton("−", "Lower") { app.setHighestHeartRate(app.zones.highest - 1) }
                Label("${app.zones.highest}", 18, Modifier.width(44.dp), FontWeight.SemiBold, align = TextAlign.Center)
                RoundButton("+", "Higher") { app.setHighestHeartRate(app.zones.highest + 1) }
            }
        }
        Soft("Zones 2 to 5 start at 60, 70, 80 and 90 percent of it. Counts for the effort too.", Modifier.padding(top = 4.dp))
    }

    Note("Health ${BuildConfig.VERSION_NAME}. " + if (sync == null) "The data stays on this phone. The app connects to nothing." else "The app connects only to ${sync.host}.")
}

private const val NOTHING = "Nothing yet"

/** A type that several sources measure, and these in the order in which they count. */
private data class Choice(val type: String, val title: String, val sources: List<String>)

/** Also with sources that have nothing new: they may count on past days. Without what was typed, which always comes first. */
private fun choices(store: Store, order: Order): List<Choice> = HealthConnect.Type.entries.mapNotNull { type ->
    val (name, delivered) = when {
        type.metric in Order.METRICS -> Sheet.typeOf(type.metric!!) to store.delivered(type.metric)
        type.session in Order.SESSIONS -> Sheet.typeOf(type.session!!) to store.delivered(type.session)
        else -> return@mapNotNull null
    }
    Choice(name, type.title, (delivered.map { it.source } - TYPED).sortedWith(order.of(name))).takeIf { it.sources.size > 1 }
}

/** For each of them, which one counts first. */
@Composable
private fun FirstSource(choices: List<Choice>, app: HealthApp, sourceName: (String) -> String) {
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    Heading("Which source counts")
    Card {
        Soft("Several sources measure these. For each day, the first one that has a value counts. What you typed in here always comes first. Tap a line to change the order.", Modifier.padding(bottom = 6.dp))
        choices.forEachIndexed { i, (type, title, all) ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { asking = type }.heightIn(min = 48.dp).padding(vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
                Label(title, 15, Modifier.weight(1f))
                Column(Modifier.weight(1.7f)) {
                    Label(atStart(sourceName(all.first())), 15)
                    for (it in all.drop(1)) Soft("then ${sourceName(it)}", size = 13)
                }
            }
        }
    }
    if (choices.any { it.type == Sheet.typeOf(Metric.HEART_RATE) }) Note("During an activity, a chest strap comes first for the heart rate.")
    choices.find { it.type == asking }?.let { (type, title, all) ->
        Question("$title: which source first?", { asking = null }) {
            fun put(source: String?) { asking = null; app.putFirst(type, source) }
            val own = app.ownOrder(type)
            Column(Modifier.selectableGroup()) {
                all.forEachIndexed { i, it ->
                    if (i > 0) Hairline()
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(i == 0, role = Role.RadioButton) { put(it) }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Label(atStart(sourceName(it)), 16, Modifier.weight(1f), if (i == 0) FontWeight.SemiBold else FontWeight.Normal)
                        if (i == 0) Label("First", 14)
                    }
                }
            }
            if (own.isEmpty()) Soft("The app chose this order: ${if (all.any { it.startsWith(OPEN_SCALE) }) "openScale, then " else ""}the source with values on the most of the last 90 days.")
            else QuietButton("Let the app decide") { put(null) }
        }
    }
}

/** "A chest strap", but an app keeps its name, such as openScale. */
private fun atStart(source: String) = if (source.startsWith("a ")) "A" + source.drop(1) else source

/** What may be read but has not arrived shares one line at the end. */
private fun lines(app: HealthApp): List<Line> {
    val lines = HealthConnect.Type.entries.map { type ->
        val delivered = type.metric?.let(app.store::delivered) ?: type.session?.let(app.store::delivered).orEmpty()
        type to Line(type.title, delivered.filter { it.source != TYPED }, app.store.progress(type.name)?.error)
    }
    val muscle = Line("Muscle", app.store.delivered(Metric.MUSCLE), app.store.progress(OPEN_SCALE)?.error)
    val (some, none) = lines.partition { (_, line) -> line.delivered.isNotEmpty() || line.state != null }
    val waiting = none.map { it.first }.filter { app.healthConnect.allowed(it.permission) }
    return some.map { it.second } + listOfNotNull(
        muscle.takeIf { it.delivered.isNotEmpty() || it.state != null },
        waiting.takeIf { it.isNotEmpty() }?.let { Line(NOTHING, emptyList(), names(it).replaceFirstChar(Char::uppercase)) },
    )
}

/** "sleep, HRV, breathing rate" */
private fun names(types: List<HealthConnect.Type>) =
    types.joinToString { type -> type.title.let { if (it[1].isUpperCase()) it else it.replaceFirstChar(Char::lowercase) } }

@Composable
private fun Heading(text: String) = Label(text, 18, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, FontWeight.SemiBold)
