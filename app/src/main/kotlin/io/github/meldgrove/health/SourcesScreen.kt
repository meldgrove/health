package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.SessionType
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

/** Where the data comes from, what is allowed, and what went wrong. */
@Composable
fun SourcesScreen(app: HealthApp, sourceName: (String) -> String, onAllowHealthConnect: () -> Unit, onAllowOpenScale: () -> Unit, onBack: () -> Unit) = Screen {
    val change by app.changes.collectAsState()
    Title("Sources") { TextButton("Done", onBack) }

    Heading("Health Connect")
    val types = HealthConnect.Type.entries
    val missing = types.filter { !app.healthConnect.allowed(it.permission) }
    val history = app.healthConnect.allowed(HealthConnect.HISTORY)
    Card {
        when {
            !app.healthConnect.available -> Label("This phone has no Health Connect.", 16)
            missing.size == types.size -> Label("Gadgetbridge and other apps pass on their data through Health Connect, which is part of Android. Allow the types this app may read.", 16)
            missing.isNotEmpty() -> Label("Not allowed: ${missing.joinToString { it.title.replaceFirstChar(Char::lowercase).replace("hRV", "HRV") }}.", 16)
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
    Card {
        lines.forEachIndexed { i, line ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                Label(line.title, 15, Modifier.weight(1f))
                androidx.compose.foundation.layout.Column(Modifier.weight(1.7f)) {
                    for (it in line.delivered) {
                        Label(sourceName(it.source), 15)
                        Soft("${records(it.count)}, newest ${moment(it.newest)}", size = 13)
                    }
                    if (line.state != null) Label(line.state, 14, color = if (line.delivered.isEmpty() && line.state == NOTHING) palette.soft else palette.warn)
                }
            }
        }
    }
    Button(if (app.reading) "Reading …" else "Read again", enabled = !app.reading, onClick = app::read)

    Heading("Heart rate zones")
    Card {
        key(app.zones) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Label("Highest heart rate", 16, Modifier.weight(1f))
                RoundButton("−", "Lower") { app.setHighestHeartRate(app.zones.highest - 1) }
                Label("${app.zones.highest}", 18, Modifier.width(44.dp), FontWeight.SemiBold, align = TextAlign.Center)
                RoundButton("+", "Higher") { app.setHighestHeartRate(app.zones.highest + 1) }
            }
        }
        Soft("Zones 2 to 5 start at 60, 70, 80 and 90 percent of it.", Modifier.padding(top = 4.dp))
    }

    Note("Health ${BuildConfig.VERSION_NAME}. The data stays on this phone: the app has no internet permission.")
}

private const val NOTHING = "Nothing yet"

private fun lines(app: HealthApp): List<Line> = HealthConnect.Type.entries.map { type ->
    val delivered = when (type) {
        HealthConnect.Type.SLEEP -> app.store.delivered(SessionType.SLEEP)
        HealthConnect.Type.ACTIVITY -> app.store.delivered(SessionType.ACTIVITY)
        HealthConnect.Type.HRV -> app.store.delivered(Metric.HRV)
        HealthConnect.Type.RESTING -> app.store.delivered(Metric.RESTING_HEART_RATE)
        HealthConnect.Type.STEPS -> app.store.delivered(Metric.STEPS)
        HealthConnect.Type.WEIGHT -> app.store.delivered(Metric.WEIGHT)
        HealthConnect.Type.BODY_FAT -> app.store.delivered(Metric.BODY_FAT)
        HealthConnect.Type.HEART_RATE -> app.store.delivered(Metric.HEART_RATE)
    }
    Line(type.title, delivered, app.store.progress(type.name)?.error ?: NOTHING.takeIf { delivered.isEmpty() })
} + app.store.delivered(Metric.MUSCLE).let { Line("Muscle", it, app.store.progress(OPEN_SCALE)?.error ?: NOTHING.takeIf { _ -> it.isEmpty() }) }

@Composable
private fun Heading(text: String) = Label(text, 18, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, FontWeight.SemiBold)
