package io.github.meldgrove.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.SleepParts
import java.util.Locale

/** Everything that is set once and rarely looked at again. */
@Composable
fun SettingsScreen(app: HealthApp, onSources: () -> Unit, onScores: () -> Unit, onQuestions: () -> Unit, onAsked: () -> Unit, onBack: () -> Unit) = Screen {
    val change by app.changes.collectAsState()
    val sync = remember(change) { app.sync.state }
    PageTitle("Settings", "", onBack)
    Way("Sources and encrypted copy", if (sync == null) "Copy is off" else "Copy is on", onSources)
    Way("Scores and heart rate zones", "Sleep you need, highest heart rate", onScores)
    Way("Journal questions", if (app.journal.on == true) "${app.journal.asked.size} chosen" else "Off", onQuestions)
    Way("Measurements to ask for", "What and how often", onAsked)
    Note("Health ${BuildConfig.VERSION_NAME}. " + if (sync == null) "The data stays on this phone. The app connects to nothing." else "The app connects only to ${sync.host}.")
}

/** What the scores and zones need to know about the person. */
@Composable
fun ScoreSettingsScreen(app: HealthApp, onBack: () -> Unit) = Screen {
    PageTitle("Scores and heart rate zones", "", onBack)
    Card {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Label("Sleep you need", 16, Modifier.weight(1f))
            RoundButton("−", "Less", app.sleepNeed > SleepParts.NEEDS.first) { app.needSleep(app.sleepNeed - 15 * MINUTE) }
            Label("%d:%02d".format(Locale.ENGLISH, app.sleepNeed / HOUR, app.sleepNeed % HOUR / MINUTE), 18, Modifier.widthIn(min = 52.dp), FontWeight.SemiBold, align = TextAlign.Center)
            RoundButton("+", "More", app.sleepNeed < SleepParts.NEEDS.last) { app.needSleep(app.sleepNeed + 15 * MINUTE) }
        }
        Soft("Hours in a night when the ones before were long enough. Counts for the sleep score.", Modifier.padding(top = 4.dp))
    }
    Card {
        key(app.zones) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Label("Highest heart rate", 16, Modifier.weight(1f))
                RoundButton("−", "Lower") { app.setHighestHeartRate(app.zones.highest - 1) }
                Label("${app.zones.highest}", 18, Modifier.widthIn(min = 44.dp), FontWeight.SemiBold, align = TextAlign.Center)
                RoundButton("+", "Higher") { app.setHighestHeartRate(app.zones.highest + 1) }
            }
        }
        Soft("Zones 2 to 5 start at 60, 70, 80 and 90 percent of it. Counts for the effort too.", Modifier.padding(top = 4.dp))
    }
}
