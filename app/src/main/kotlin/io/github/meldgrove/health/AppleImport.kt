package io.github.meldgrove.health

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.APPLE
import io.github.meldgrove.health.core.Apple
import io.github.meldgrove.health.core.FileProblem
import io.github.meldgrove.health.core.Record
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.Locale

/** Takes over what a person measured before, from the export of Apple Health. */
class AppleImport(app: HealthApp) : FileImport(app) {
    /** How many entries of the file were read. Nobody knows how many there are. */
    private var read by mutableIntStateOf(0)
    override val state get() = if (read == 0) super.state else "%,d entries read …".format(Locale.ENGLISH, read)

    fun open(uri: Uri) = run {
        val some = mutableListOf<Record>()
        var size = 0
        var values = 0
        fun store() { app.store.put(some); some.clear(); values += size; size = 0 }
        try {
            app.store.together {
                stream(uri).use { file ->
                    Apple(file, ZoneId.systemDefault()) { read = it }.read {
                        some += it
                        size += it.samples.size + it.sessions.size
                        if (size >= 5000) store()
                    }
                }
                store()
            }
        } finally {
            read = 0
        }
        result = if (values == 0) "There is nothing in this file that the app can use." else "Imported: %,d values.".format(Locale.ENGLISH, values)
    }

    private fun stream(uri: Uri): InputStream = try {
        app.contentResolver.openInputStream(uri)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } ?: throw FileProblem("This file could not be read.")

    fun remove() = removing(APPLE)
}

@Composable
fun AppleScreen(app: HealthApp, onPick: () -> Unit, onBack: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    ImportScreen(
        app, app.apple, APPLE, "Apple Health", "Choose the export from your iPhone. You don't need to unpack the ZIP. A large one takes a few minutes: keep Health open meanwhile.",
        app.apple.problem, onPick, app.apple::remove, onBack,
    ) { Way("How to get the export", "On your iPhone, in the Health app") { asking = true } }
    if (asking) Sheet("How to get the export", { asking = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("1. On your iPhone, open Health and tap your picture at the top.", 16)
            Label("2. Tap \"Export All Health Data\" and wait. It can take several minutes.", 16)
            Label("3. Bring the ZIP to this phone, for example with a cable or your cloud storage. Whoever has the file can read your health data.", 16)
            Label("4. Choose it here, then delete it on both phones.", 16)
        }
    }
}
