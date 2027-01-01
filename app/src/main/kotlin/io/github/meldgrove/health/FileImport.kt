package io.github.meldgrove.health

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.meldgrove.health.core.FileProblem
import java.io.IOException
import java.util.Locale

/** Something that takes values from a file the person has picked. */
abstract class FileImport(protected val app: HealthApp) {
    var running by mutableStateOf(false)
        private set

    /** What a button says meanwhile. */
    open val state get() = doing
    private var doing by mutableStateOf("")

    /** What came out of it. */
    var result by mutableStateOf<String?>(null)
        protected set
    var problem by mutableStateOf<String?>(null)
        protected set

    protected fun bytes(uri: Uri): ByteArray = try {
        app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } ?: throw FileProblem("This file could not be read.")

    /** Takes back what came from a [source]. */
    protected fun removing(source: String) = run("Removing …") { app.store.remove(source) }

    /** Leaving the app does not stop it. If Android ends the app, nothing of it is stored. */
    protected fun run(doing: String = "Importing …", work: () -> Unit) {
        if (running) return
        this.doing = doing
        running = true
        problem = null
        result = null
        app.keep {
            try {
                work()
            } catch (e: FileProblem) {
                problem = e.message
            } finally {
                running = false
            }
        }
    }
}

/** Brings back what the person's server has. */
class RestoreImport(app: HealthApp) : FileImport(app) {
    fun open(uri: Uri) = run {
        val (count, file) = app.sync.restore(bytes(uri))
        file.highestHeartRate?.let(app::restoreHighestHeartRate)
        app.restoreFirst(file.first)
        file.profile?.let { app.tell(app.profile.filledFrom(it)) }
        result = if (count == 0) "Restore complete, without new values." else "Restored: %,d values.".format(Locale.ENGLISH, count)
    }
}
