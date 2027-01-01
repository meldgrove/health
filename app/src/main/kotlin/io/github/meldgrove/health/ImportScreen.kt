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
import io.github.meldgrove.health.core.appOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What came from it. [any]: also if everything was deleted one by one, because that is remembered until the import is removed. */
private class There(val any: Boolean, val months: String, val types: List<Pair<String, Long>>)

/** Values from a file, from a [source] of its own. [about]: what there is to import, as long as nothing is there. */
@Composable
fun ImportScreen(
    app: HealthApp, import: FileImport, source: String, title: String, about: String, problem: String?,
    onPick: () -> Unit, onRemove: () -> Unit, onBack: () -> Unit, more: @Composable () -> Unit = {},
) = Screen {
    val change by app.changes.collectAsState()
    // Null until the database has answered.
    val there by produceState<There?>(null, change) {
        value = withContext(Dispatchers.IO) { There(app.store.has(source), app.store.span { appOf(it) == source }?.let(::months).orEmpty(), app.store.since { appOf(it) == source }) }
    }
    var removing by rememberSaveable { mutableStateOf(false) }
    PageTitle(title, there?.months ?: " ", onBack)
    val messages = @Composable {
        val message = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
        import.result?.let { Label(it, 14, message) }
        problem?.let { Label(it, 14, message, color = palette.warn) }
    }
    there?.let { there ->
        if (!there.any) Card {
            Label(about, 16)
            messages()
            Button(if (import.running) import.state else "Choose a file", Modifier.padding(top = 12.dp), !import.running, onPick)
        } else {
            if (there.types.isNotEmpty()) Card { there.types.forEachIndexed { i, (type, since) ->
                if (i > 0) Hairline()
                Line(type, Modifier.padding(vertical = 10.dp)) { Soft("since ${month(since)}") }
            } }
            messages()
            if (import.running) Button(import.state, enabled = false) {} else {
                QuietButton("Import another file", onClick = onPick)
                QuietButton("Remove the import", warn = true) { removing = true }
            }
        }
        more()
        Note("Your other sources count first. The import fills in the days they don't have.")
    }
    if (removing) Question("Remove the import?", { removing = false }) {
        Label("Everything that came from $title files goes, here and in the encrypted copy. You can import the files again.", 16)
        Button("Remove") { removing = false; onRemove() }
    }
}
