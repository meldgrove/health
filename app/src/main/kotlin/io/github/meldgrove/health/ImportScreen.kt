package io.github.meldgrove.health

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Values from a file, from a [source] of its own. [about]: what there is to import, as long as nothing is there. */
@Composable
fun ImportScreen(
    app: HealthApp, import: FileImport, source: String, title: String, about: String, problem: String?,
    onPick: () -> Unit, onRemove: () -> Unit, onBack: () -> Unit, more: @Composable () -> Unit = {},
) = Screen {
    val change by app.changes.collectAsState()
    // Null until the database has answered.
    val there by produceState<Pair<String, List<Pair<String, Long>>>?>(null, change) {
        value = withContext(Dispatchers.IO) { app.store.span { it == source }?.let(::months).orEmpty() to app.store.since(source) }
    }
    var removing by rememberSaveable { mutableStateOf(false) }
    val (months, types) = there ?: (" " to null)
    PageTitle(title, months, onBack)
    val messages = @Composable {
        val message = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
        import.result?.let { Label(it, 14, message) }
        problem?.let { Label(it, 14, message, color = palette.warn) }
    }
    if (types != null) {
        if (types.isEmpty()) Card {
            Label(about, 16)
            messages()
            Button(if (import.running) "Importing …" else "Choose a file", Modifier.padding(top = 12.dp), !import.running, onPick)
        } else {
            Card { types.forEachIndexed { i, (type, since) ->
                if (i > 0) Hairline()
                Line(type, Modifier.padding(vertical = 10.dp)) { Soft("since ${month(since)}") }
            } }
            messages()
            Button(if (import.running) "Importing …" else "Import another file", enabled = !import.running, onClick = onPick)
            if (!import.running) QuietButton("Remove the import") { removing = true }
        }
        more()
        Note("Your other sources count first. The import fills in the days they don't have.")
    }
    if (removing) Question("Remove the import?", { removing = false }) {
        Label("Everything that came from $title files goes, here and in the encrypted copy. You can import the files again.", 16)
        Button("Remove") { removing = false; onRemove() }
    }
}
