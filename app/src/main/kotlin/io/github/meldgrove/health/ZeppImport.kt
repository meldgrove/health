package io.github.meldgrove.health

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.ZEPP
import io.github.meldgrove.health.core.Zepp
import io.github.meldgrove.health.core.ZeppProblem
import io.github.meldgrove.health.core.listed
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Takes over what a person measured before, from files of their Zepp account. */
class ZeppImport(private val app: HealthApp) {
    /** The file that waits for its password. */
    var waiting by mutableStateOf<Zepp?>(null)
        private set
    var running by mutableStateOf(false)
        private set

    /** What came out of it. */
    var result by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    fun open(uri: Uri) = run {
        val bytes = try {
            app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: throw ZeppProblem("This file could not be read.")
        val file = Zepp(bytes, ZoneId.systemDefault())
        if (file.needsPassword) waiting = file else store(file, "")
    }

    fun unlock(password: String) {
        val file = waiting ?: return
        run { store(file, password) }
    }

    fun cancel() {
        waiting = null
        problem = null
    }

    fun remove() {
        result = null
        app.keep { remove(ZEPP) }
    }

    /** Leaving the app does not stop it. If Android ends the app, nothing of it is stored. */
    private fun run(work: () -> Unit) {
        if (running) return
        running = true
        problem = null
        result = null
        app.keep {
            try {
                work()
            } catch (e: ZeppProblem) {
                problem = e.message
                if (!e.password) waiting = null
            } finally {
                running = false
            }
        }
    }

    private fun store(file: Zepp, password: String) {
        val counts = sortedMapOf<Metric?, Int>(nullsFirst())
        val some = mutableListOf<Record>()
        app.store.together {
            file.read(password) {
                for (metric in it.samples.map { sample -> sample.metric }.distinct().ifEmpty { listOf(null) }) counts.merge(metric, 1, Int::plus)
                some += it
                if (some.size >= 20) { app.store.put(some); some.clear() }
            }
            app.store.put(some)
        }
        waiting = null
        result = if (counts.isEmpty()) "There is nothing in this file that the app can use." else "Imported: ${listed(counts.map { (metric, count) ->
            fun number(one: String) = if (count == 1) "1 $one" else "%,d ${one}s".format(Locale.ENGLISH, count)
            when (metric) {
                // A record without samples is a night.
                null -> number("night")
                Metric.HEART_RATE -> "heart rate of ${number("day")}"
                Metric.STEPS -> "steps of ${number("day")}"
                Metric.WEIGHT -> number("weight")
                Metric.HRV -> "HRV of ${number("night")}"
                else -> "resting heart rate of ${number("night")}"
            }
        })}."
    }
}

@Composable
fun ZeppCard(app: HealthApp, change: Int, onPick: () -> Unit) {
    val zepp = app.zepp
    val there by produceState(false, change) { value = withContext(Dispatchers.IO) { app.store.has(ZEPP) } }
    var removing by rememberSaveable { mutableStateOf(false) }
    Card {
        Label("Did you use the Zepp app before? This app can take over sleep, heart rate, steps and weight from your export, a ZIP file with a password.", 16)
        Soft("Where another source has values for the same day, those count.", Modifier.padding(top = 4.dp))
        val message = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
        zepp.result?.let { Label(it, 14, message) }
        if (zepp.waiting == null) zepp.problem?.let { Label(it, 14, message, color = palette.warn) }
        Button(if (zepp.running) "Importing …" else "Choose a file", Modifier.padding(top = 12.dp), !zepp.running, onPick)
        if (there && !zepp.running) QuietButton("Remove the import", Modifier.padding(top = 8.dp)) { removing = true }
    }
    if (removing) Question("Remove the import?", { removing = false }) {
        Label("Everything that came from Zepp files goes, here and in the encrypted copy. You can import the files again.", 16)
        Button("Remove") { removing = false; zepp.remove() }
    }
    // Gone while it runs, because nothing can be cancelled then.
    if (zepp.waiting != null && !zepp.running) Question("Password of the export", zepp::cancel) {
        var password by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        val unlock = { if (password.isNotEmpty()) zepp.unlock(password) }
        val shape = RoundedCornerShape(14.dp)
        Soft("The one you got with the export, not that of your account.")
        BasicTextField(
            password, { password = it }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Password" },
            textStyle = style(18, FontWeight.Medium, palette.ink, TextAlign.Start), singleLine = true, cursorBrush = SolidColor(palette.ink),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { unlock() }),
        ) { Box(Modifier.heightIn(min = 52.dp).background(palette.ground, shape).border(1.dp, palette.hair, shape).padding(horizontal = 12.dp), Alignment.CenterStart) { it() } }
        zepp.problem?.let { Label(it, 14, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.warn) }
        Button("Import", enabled = password.isNotEmpty(), onClick = unlock)
    }
}
