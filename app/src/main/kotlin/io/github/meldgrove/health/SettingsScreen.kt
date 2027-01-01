package io.github.meldgrove.health

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/** Everything that is set once and rarely looked at again. */
@Composable
fun SettingsScreen(app: HealthApp, onSources: () -> Unit, onProfile: () -> Unit, onQuestions: () -> Unit, onAsked: () -> Unit, onBack: () -> Unit) = Screen {
    val change by app.changes.collectAsState()
    val sync = remember(change) { app.sync.state }
    PageTitle("Settings", "", onBack)
    Way("Profile", "Height, sleep you need, highest heart rate", onProfile)
    Way("Sources and encrypted copy", if (sync == null) "Copy is off" else "Copy is on", onSources)
    Way("Journal questions", if (app.journal.on == true) "${app.journal.asked.size} chosen" else "Off", onQuestions)
    Way("Measurements to ask for", "What and how often", onAsked)
    Note("Health ${BuildConfig.VERSION_NAME}. " + if (sync == null) "The data stays on this phone. The app connects to nothing." else "The app connects only to ${sync.host}.")
}
