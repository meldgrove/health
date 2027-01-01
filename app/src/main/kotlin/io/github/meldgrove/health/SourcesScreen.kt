package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.APPLE
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Sheet
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.ZEPP
import io.github.meldgrove.health.core.appOf
import io.github.meldgrove.health.core.isImport
import io.github.meldgrove.health.core.records
import io.github.meldgrove.health.core.shortText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val MOMENT = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
private val OLD_MOMENT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/** "today, 13:20", "3 Jan, 13:20" or "3 Jan 2025" */
internal fun moment(time: Long): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).let {
    val today = LocalDate.now()
    if (it.toLocalDate() == today) "today, ${TIME.format(it)}" else (if (it.year == today.year) MOMENT else OLD_MOMENT).format(it)
}

internal fun month(time: Long): String = MONTH.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

/** "Jun 2026 to Dec 2026" */
internal fun months(span: Pair<Long, Long>): String = listOf(span.first, span.second).map(::month).distinct().joinToString(" to ")

/** How a source is doing, in a few words. [warn]: it needs the person. [there]: it has delivered something. */
class Status(val text: String, val warn: Boolean = false, val there: Boolean = false)

/** All that is listed on the page Sources. Read from the database, so not on the main thread. */
class SourceStates(val healthConnect: Status, val openScale: Status, val zepp: Status, val apple: Status) {
    /** For the page that leads there: what needs the person first. */
    val all: Status = listOf("Health Connect" to healthConnect, "openScale" to openScale, "Zepp" to zepp, "Apple Health" to apple).let { all ->
        val there = all.count { it.second.there }
        all.find { it.second.warn }?.let { (name, status) -> Status("$name: ${status.text.replaceFirstChar(Char::lowercase)}", warn = true) } ?:
            Status(if (there == 0) all.find { it.second.text == WAITING }?.second?.text ?: "Nothing connected yet" else if (there == 1) "1 source, all fine" else "$there sources, all fine")
    }

    companion object {
        private const val WAITING = "Nothing has arrived yet"

        fun of(app: HealthApp) = SourceStates(healthConnect(app), openScale(app), if (app.zepp.waiting != null) Status("Waits for its password", warn = true) else imported(app, ZEPP, app.zepp), imported(app, APPLE, app.apple))

        private fun healthConnect(app: HealthApp): Status {
            val connect = app.healthConnect
            val types = HealthConnect.Type.entries
            val missing = types.count { !connect.allowed(it.permission) }
            val newest = app.store.span { !it.startsWith(OPEN_SCALE) && it != TYPED && !isImport(it) }?.second
            fun warn(text: String) = Status(text, warn = true, there = newest != null)
            return when {
                !connect.available -> Status("Not on this phone")
                missing == types.size -> if (newest == null) Status("Not connected") else warn("No access any more")
                types.any { connect.allowed(it.permission) && app.store.progress(it.name)?.error != null } -> warn("Some data could not be read")
                missing > 0 -> warn(if (missing == 1) "1 type is not allowed" else "$missing types are not allowed")
                !connect.allowed(HealthConnect.HISTORY) -> warn("Only the last 30 days are allowed")
                newest == null -> Status(WAITING)
                else -> Status("Newest ${moment(newest)}", there = true)
            }
        }

        private fun openScale(app: HealthApp): Status {
            val newest = app.store.span { it == OPEN_SCALE }?.second
            return when {
                !app.openScale.installed -> Status("Not installed", there = newest != null)
                !app.openScale.allowed -> if (newest == null) Status("Not connected") else Status("No access any more", warn = true, there = true)
                app.store.progress(OPEN_SCALE)?.error != null -> Status("Could not be read", warn = true, there = newest != null)
                newest == null -> Status(WAITING)
                else -> Status("Newest ${moment(newest)}", there = true)
            }
        }

        private fun imported(app: HealthApp, source: String, import: FileImport): Status {
            import.problem?.let { return Status(it, warn = true, there = app.store.has(source)) }
            val span = app.store.span { appOf(it) == source } ?: return Status("Bring your old data here")
            return Status(months(span), there = true)
        }
    }
}

/** Null until the database has answered. */
@Composable
fun sourceStates(app: HealthApp): SourceStates? {
    val change by app.changes.collectAsState()
    return produceState<SourceStates?>(null, change) { value = withContext(Dispatchers.IO) { SourceStates.of(app) } }.value
}

/** Where the values come from, one line each. Everything else is a page further. */
@Composable
fun SourcesScreen(app: HealthApp, onHealthConnect: () -> Unit, onOpenScale: () -> Unit, onZepp: () -> Unit, onApple: () -> Unit, onFirst: () -> Unit, onBack: () -> Unit) = Screen {
    val states = sourceStates(app)
    fun way(title: String, status: Status?, open: () -> Unit) = WayTo(title, status?.text ?: " ", status?.warn == true, open)
    PageTitle("Sources", "", onBack)
    Section("Connection")
    Ways(listOf(way("Health Connect", states?.healthConnect, onHealthConnect), way("openScale", states?.openScale, onOpenScale)))
    Section("Import")
    fun way(title: String, import: FileImport, status: Status?, open: () -> Unit) = way(title, if (import.running) Status(import.state) else status, open)
    Ways(listOf(way("Zepp", app.zepp, states?.zepp, onZepp), way("Apple Health", app.apple, states?.apple, onApple)))
    if (choices(app).isNotEmpty()) Way("Which source counts", "Where several measure the same", onFirst)
}

@Composable
private fun Section(text: String) = Label(text, 14, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, FontWeight.SemiBold, palette.soft)

@Composable
fun HealthConnectScreen(app: HealthApp, sourceName: (String) -> String, onAllow: () -> Unit, onBack: () -> Unit) = Screen {
    app.changes.collectAsState().value
    PageTitle("Health Connect", "", onBack)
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
            Button("Allow access", Modifier.padding(top = 12.dp), onClick = onAllow)
        }
    }
    Arrived(app, sourceName, missing.size < types.size) { it != TYPED && !it.startsWith(OPEN_SCALE) && !isImport(it) }
}

@Composable
fun OpenScaleScreen(app: HealthApp, sourceName: (String) -> String, onAllow: () -> Unit, onBack: () -> Unit) = Screen {
    app.changes.collectAsState().value
    PageTitle("openScale", "", onBack)
    val people = app.openScale.people
    Card {
        when {
            !app.openScale.installed -> Label("Not installed. openScale reads many Bluetooth scales, and this app takes weight, body fat and muscle from it.", 16)
            !app.openScale.allowed -> {
                Label("Allow this app to read weight, body fat and muscle from openScale.", 16)
                Button("Allow access to openScale", Modifier.padding(top = 12.dp), onClick = onAllow)
            }
            people.isEmpty() -> Label("Allowed, but openScale has no person yet.", 16)
            people.size == 1 -> Label("Reads the measurements of ${people.single().name}.", 16)
            else -> {
                Label("Whose measurements?", 16)
                for ((id, name) in people) Row(
                    Modifier.fillMaxWidth().selectable(id == app.openScale.person, enabled = !app.reading, role = Role.RadioButton) { app.openScale.person = id; app.read() }.padding(vertical = 13.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Label(name, 16, Modifier.weight(1f), if (id == app.openScale.person) FontWeight.SemiBold else FontWeight.Normal)
                    if (id == app.openScale.person) Label("Chosen", 14)
                }
            }
        }
    }
    Arrived(app, sourceName, app.openScale.allowed) { it == OPEN_SCALE }
}

private class Line(val title: String, val delivered: List<Delivered>, val state: String?)

/** What some sources have delivered of each type, and what went wrong. Without access any more, what there is stays. */
@Composable
private fun Arrived(app: HealthApp, sourceName: (String) -> String, access: Boolean, from: (String) -> Boolean) {
    val change by app.changes.collectAsState()
    val lines by produceState<List<Line>?>(null, change) { value = withContext(Dispatchers.IO) { lines(app, from) } }
    if (!access && lines.isNullOrEmpty()) return
    Section("What has arrived")
    Card {
        if (lines?.isEmpty() == true) Label(NOTHING, 16, color = palette.soft)
        lines.orEmpty().forEachIndexed { i, line ->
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
    if (access) Button(if (app.reading) "Reading …" else "Read again", enabled = !app.reading, onClick = app::read)
}

private const val NOTHING = "Nothing yet"

/** What may be read but has not arrived shares one line at the end. */
private fun lines(app: HealthApp, from: (String) -> Boolean): List<Line> {
    if (from(OPEN_SCALE)) {
        val error = app.store.progress(OPEN_SCALE)?.error
        return listOf(Metric.WEIGHT, Metric.BODY_FAT, Metric.MUSCLE).map { Line(it.title, app.store.delivered(it).filter { from(it.source) }, null) }.filter { it.delivered.isNotEmpty() } +
            listOfNotNull(error?.let { Line("Problem", emptyList(), it) })
    }
    val lines = HealthConnect.Type.entries.map { type ->
        val delivered = type.metric?.let(app.store::delivered) ?: type.session?.let(app.store::delivered).orEmpty()
        type to Line(type.title, delivered.filter { from(it.source) }, app.store.progress(type.name)?.error)
    }
    val (some, none) = lines.partition { (_, line) -> line.delivered.isNotEmpty() || line.state != null }
    val waiting = none.map { it.first }.filter { app.healthConnect.allowed(it.permission) }
    return some.map { it.second } + listOfNotNull(waiting.takeIf { it.isNotEmpty() }?.let { Line(NOTHING, emptyList(), names(it).replaceFirstChar(Char::uppercase)) })
}

/** "sleep, HRV, breathing rate" */
private fun names(types: List<HealthConnect.Type>) =
    types.joinToString { type -> type.title.let { if (it[1].isUpperCase()) it else it.replaceFirstChar(Char::lowercase) } }

/** A type that several sources measure, and these in the order in which they count. */
private data class Choice(val type: String, val title: String, val sources: List<String>)

@Composable
private fun choices(app: HealthApp): List<Choice> {
    val order = app.snapshot?.order
    return produceState(emptyList<Choice>(), order) { value = if (order == null) emptyList() else withContext(Dispatchers.IO) { choices(app.store, order) } }.value
}

/** Also with sources that have nothing new: they may count on past days. Without what was typed, which always comes first. */
private fun choices(store: Store, order: Order): List<Choice> = HealthConnect.Type.entries.mapNotNull { type ->
    val (name, sources) = when {
        type.metric in Order.METRICS -> Sheet.typeOf(type.metric!!) to store.sources(type.metric)
        type.session in Order.SESSIONS -> Sheet.typeOf(type.session!!) to store.sources(type.session)
        else -> return@mapNotNull null
    }
    Choice(name, type.title, (sources - TYPED).sortedWith(order.of(name))).takeIf { it.sources.size > 1 }
}

/** For each type that several sources measure, which one counts first. */
@Composable
fun FirstSourceScreen(app: HealthApp, sourceName: (String) -> String, appName: (String) -> String, onBack: () -> Unit) = Screen {
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val choices = choices(app)
    PageTitle("Which source counts", "", onBack)
    Note("For each day, the first source that has a value counts. What you typed in here always comes first.")
    if (choices.isNotEmpty()) Ways(choices.map { (type, title, all) ->
        WayTo(title, shortText(all.first(), appName) + ", then " + if (all.size == 2) shortText(all[1], appName) else "${all.size - 1} others") { asking = type }
    })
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
