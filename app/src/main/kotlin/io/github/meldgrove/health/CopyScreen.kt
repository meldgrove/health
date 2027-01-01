package io.github.meldgrove.health

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Mailbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Not a data class: the same link opened again is a new question, and the page scrolls to it. */
class Offer(val mailbox: Mailbox)

/** For the page that leads there: what needs the person first. */
@Composable
fun copyStatus(app: HealthApp): Status? {
    val change by app.changes.collectAsState()
    return produceState<Status?>(null, change) {
        value = withContext(Dispatchers.IO) {
            val sync = app.sync.state
            when {
                sync == null -> Status("Off")
                !app.sync.networkAllowed -> Status("The network is not allowed", warn = true)
                sync.error != null -> Status(sync.error, warn = true)
                !app.healthConnect.allowed(HealthConnect.BACKGROUND) || !app.sync.unrestricted -> Status("May not send while the app is closed", warn = true)
                sync.sentAt == null || app.unsent() -> Status("Not everything is sent yet")
                else -> Status("Everything sent, last checked ${moment(sync.sentAt)}")
            }
        }
    }.value
}

/** The encrypted copy on the person's own server. */
@Composable
fun CopyScreen(
    app: HealthApp, onAllowNetwork: () -> Unit, onAllowBackground: () -> Unit, onOpenSettings: () -> Unit, onPickRestore: () -> Unit,
    offered: Offer?, pasteProblem: String?, onPaste: () -> Unit, onAnswer: (Boolean) -> Unit, onBack: () -> Unit,
) = Screen(offered) {
    val change by app.changes.collectAsState()
    PageTitle("Encrypted copy", "", onBack)
    if (offered != null) Card {
        Label("Send your health data to ${offered.mailbox.host}?", 18, weight = FontWeight.SemiBold)
        Label("Everything stored in this app and everything new goes there, encrypted. Whoever made the link can read it.", 16, Modifier.padding(top = 6.dp))
        Label("Only agree if you made the link yourself on your own server.", 16, Modifier.padding(top = 6.dp), FontWeight.SemiBold)
        Button("Send my data there", Modifier.padding(top = 12.dp)) { onAnswer(true) }
        QuietButton("Cancel", Modifier.padding(top = 8.dp)) { onAnswer(false) }
    }
    val sync = remember(change) { app.sync.state }
    val unsent by produceState(false, change) { value = withContext(Dispatchers.IO) { app.unsent() } }
    Card {
        if (sync == null) {
            Label("Off. The data exists only on this phone.", 16)
            Soft("With a server of your own, the app can keep a copy there. Scan the code your server shows with the camera, or copy its link and paste it here.", Modifier.padding(top = 4.dp))
            QuietButton("Paste link", Modifier.padding(top = 12.dp), onClick = onPaste)
            if (pasteProblem != null) Label(pasteProblem, 14, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = palette.warn)
        } else {
            Label("On, through ${sync.host}", 16)
            sync.error?.let { Label(it, 14, Modifier.padding(top = 4.dp), color = palette.warn) }
            Soft(
                when {
                    sync.sentAt == null -> "Not everything is sent yet."
                    sync.error != null -> "Everything up to ${moment(sync.sentAt)} was sent."
                    unsent -> "Not everything is sent yet, last checked ${moment(sync.sentAt)}."
                    else -> "Everything sent, last checked ${moment(sync.sentAt)}."
                },
                Modifier.padding(top = 4.dp),
            )
            Soft(if (sync.fetchedAt == null) "Your server has not fetched anything yet." else "Your server last looked ${moment(sync.fetchedAt)}.")
            if (!app.sync.networkAllowed) Button("Allow network", Modifier.padding(top = 12.dp), onClick = onAllowNetwork)
            if (!app.healthConnect.allowed(HealthConnect.BACKGROUND)) {
                Soft("The app reads Health Connect only while it is open. Allow the background to send new data every hour.", Modifier.padding(top = 8.dp))
                Button("Allow in the background", Modifier.padding(top = 12.dp), onClick = onAllowBackground)
            } else if (!app.sync.unrestricted) {
                Soft("To save battery, Android may not let the app send while it is closed. Under \"App battery usage\", tap \"Allow background usage\" and choose \"Unrestricted\".", Modifier.padding(top = 8.dp))
                Button("Open app settings", Modifier.padding(top = 12.dp), onClick = onOpenSettings)
            }
            QuietButton("Turn off", Modifier.padding(top = 12.dp), onClick = app::turnSyncOff)
        }
    }
    if (sync != null) RestoreCard(app.restore, onPickRestore)
}

@Composable
private fun RestoreCard(restore: RestoreImport, onPick: () -> Unit) = Card {
    Label("New phone?", 16, weight = FontWeight.SemiBold)
    Label("Your server can give your history back. Run \"node health.mjs restore FILE\" there, bring the file to this phone and choose it here. It is encrypted.", 16, Modifier.padding(top = 4.dp))
    val message = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
    restore.result?.let { Label(it, 14, message) }
    restore.problem?.let { Label(it, 14, message, color = palette.warn) }
    QuietButton(if (restore.running) "Restoring …" else "Restore from a file", Modifier.padding(top = 12.dp)) { if (!restore.running) onPick() }
}
