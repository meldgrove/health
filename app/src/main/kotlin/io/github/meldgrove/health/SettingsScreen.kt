package io.github.meldgrove.health

import androidx.compose.runtime.Composable

/** Everything that is set once and rarely looked at again. */
@Composable
fun SettingsScreen(app: HealthApp, onProfile: () -> Unit, onSources: () -> Unit, onCopy: () -> Unit, onQuestions: () -> Unit, onAsked: () -> Unit, onBack: () -> Unit) = Screen {
    val sources = sourceStates(app)?.all
    val copy = copyStatus(app)
    PageTitle("Settings", "", onBack)
    Ways(listOf(
        WayTo("Profile", "Height, sleep you need, highest heart rate", onClick = onProfile),
        // A space keeps the place of what the database has not answered yet.
        WayTo("Sources", sources?.text ?: " ", sources?.warn == true, onSources),
        WayTo("Encrypted copy", copy?.text ?: " ", copy?.warn == true, onCopy),
        WayTo("Journal questions", if (app.journal.on == true) "${app.journal.asked.size} chosen" else "Off", onClick = onQuestions),
        WayTo("Measurements to ask for", "What and how often", onClick = onAsked),
    ))
    val host = app.sync.state?.host
    Note("Health ${BuildConfig.VERSION_NAME}. " + if (host == null) "The data stays on this phone. The app connects to nothing." else "The app connects only to $host.")
}
