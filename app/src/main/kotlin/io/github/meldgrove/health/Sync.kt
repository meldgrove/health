package io.github.meldgrove.health

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.content.edit
import io.github.meldgrove.health.core.Box
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.FileProblem
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Restore
import io.github.meldgrove.health.core.packageText
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** How the copy is doing. [fetchedAt]: when the person's server last looked into the mailbox. */
data class SyncState(val host: String, val sentAt: Long?, val fetchedAt: Long?, val error: String?)

/**
 * Sends changed days to the person's own mailbox, encrypted. Off until a link
 * is accepted; before that, the app connects to nothing. docs/sync.md.
 */
class Sync(private val context: Context, private val store: Store) {
    private val saved = context.getSharedPreferences("sync", Context.MODE_PRIVATE)

    private val mailbox: Mailbox?
        get() = saved.getString("mailbox", null)?.let { Mailbox(it, saved.getString("key", null)!!) }

    val state: SyncState?
        get() = mailbox?.let { SyncState(it.host, time("sent"), time("fetched"), if (networkAllowed) saved.getString("error", null) else NO_NETWORK) }

    /** Always true on most phones. GrapheneOS lets the person decide, and an update that asks for it first starts without it. */
    val networkAllowed get() = context.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED

    /** Otherwise Android may hold the hourly job back for many hours. The person decides it under "App battery usage". */
    val unrestricted get() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    private fun time(name: String) = saved.getLong(name, 0).takeIf { it > 0 }

    /** Starts from nothing, so the new place gets everything. */
    fun turnOn(mailbox: Mailbox) {
        saved.edit(commit = true) {
            for (name in listOf("sent", "fetched", "error", "format", "settings")) remove(name)
            putString("mailbox", mailbox.address)
            putString("key", mailbox.key)
        }
        SyncJob.schedule(context, true)
    }

    /** Android drops the job for good when the person stops the app in Android's settings. */
    fun restoreJob() {
        if (mailbox != null) SyncJob.schedule(context, true)
    }

    /** What was sent stays where it is. */
    fun turnOff() {
        saved.edit(commit = true) { for (name in listOf("mailbox", "key", "sent", "fetched", "error", "settings")) remove(name) }
        SyncJob.schedule(context, false)
    }

    /** Sends until nothing is left. What fails stays on the list for the next time. */
    fun send(highestHeartRate: Int?, profile: Profile?, order: Order, onProgress: () -> Unit) {
        val mailbox = mailbox?.takeIf { networkAllowed } ?: return
        val box = Box(mailbox.key)
        // A new mailbox, or an update has replaced the format and the server could not read what was on its way.
        if (saved.getInt("format", 1) != Box.FORMAT) {
            store.sendAll()
            saved.edit(commit = true) { putInt("format", Box.FORMAT) }
        }
        // A change of these alone has to arrive too.
        val person = store.person()?.text
        val settings = settings(highestHeartRate, profile, order, person)
        val error = try {
            var fetched = call(mailbox, box, "status", null)
            while (true) {
                // Before the sheets: under the number of a file, they may only go out after it was read.
                val phone = phone
                val sheets = store.waiting(PACKAGE)
                if (sheets.isEmpty() && saved.getString("settings", null) == settings) break
                val sealed = box.seal(packageText(nextNumber(), phone, highestHeartRate, profile, order, person, sheets.map { it.sheet.json() }))
                // Turned off or moved to another mailbox meanwhile: nothing more goes to this one.
                if (this.mailbox != mailbox) return
                fetched = call(mailbox, box, "packages", sealed)
                if (this.mailbox != mailbox) return
                store.sent(sheets)
                saved.edit { putString("settings", settings) }
                onProgress()
            }
            saved.edit { putLong("sent", System.currentTimeMillis()); putLong("fetched", fetched ?: 0) }
            null
        } catch (e: Refused) {
            e.message
        } catch (_: IOException) {
            "The mailbox could not be reached. The app tries again later."
        }
        if (this.mailbox == mailbox) saved.edit { putString("error", error) }
    }

    /** A package without its number and sheets. */
    private fun settings(highestHeartRate: Int?, profile: Profile?, order: Order, person: String?) = packageText(0, null, highestHeartRate, profile, order, person, emptyList())

    /** Whether something still has to be sent. */
    fun unsent(highestHeartRate: Int?, profile: Profile?, order: Order): Boolean =
        store.unsent() || saved.getString("settings", null) != settings(highestHeartRate, profile, order, store.person()?.text)

    /**
     * Tells phones apart. After a history was restored, the number that came with it. Null if this
     * phone already sent before there were such numbers: the server then knows it has everything.
     */
    private val phone: Long?
        get() {
            if ("phone" !in saved && "number" !in saved) saved.edit(commit = true) { putLong("phone", Random.nextLong(1, 1L shl 53)) }
            return saved.getLong("phone", 0).takeIf { it > 0 }
        }

    /**
     * Stores what the person's server had, and tells it everything once more, now as the phone
     * that has all of it. Returns how many values are new here, and the file.
     */
    fun restore(file: ByteArray): Pair<Int, Restore> {
        val restore = Restore.open(file, mailbox?.key ?: throw FileProblem("Connect this phone to your server first."))
        var count = 0
        store.together { restore.read { count += store.restore(it, restore.person?.let(Person::of)) } }
        if (count > 0 || phone != restore.phone) {
            store.sendAll()
            saved.edit(commit = true) { putLong("phone", restore.phone) }
        }
        return count to restore
    }

    /** Later than every number before, also after the app was installed again. */
    private fun nextNumber(): Long = maxOf(System.currentTimeMillis(), saved.getLong("number", 0) + 1).also { saved.edit(commit = true) { putLong("number", it) } }

    private class Refused(message: String) : Exception(message)

    /** Returns when the server last fetched, or null if it never did. */
    private fun call(mailbox: Mailbox, box: Box, path: String, body: ByteArray?): Long? {
        val connection = URL("${mailbox.address}/api/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer ${box.writeToken}")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/octet-stream")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            when (status) {
                401 -> throw Refused("The mailbox does not know this phone. Turn the copy off and connect it with a new link.")
                507 -> throw Refused("The mailbox is full, because your server has not fetched anything for a while.")
            }
            if (status !in 200..299) throw Refused("The mailbox answered with an error ($status). The app tries again later.")
            val answer = try {
                Json.parseToJsonElement(connection.inputStream.use { it.readBytes().decodeToString() }) as? JsonObject
            } catch (_: SerializationException) {
                null
            }
            if (answer == null || "fetched" !in answer) throw Refused("There is no mailbox at this address.")
            return (answer["fetched"] as? JsonPrimitive)?.longOrNull
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val NO_NETWORK = "Nothing is sent, because this app may not use the network."

        /** Characters before compression; about a month of data. */
        const val PACKAGE = 2_000_000
    }
}

/** Reads and sends about every hour while the app is closed. Exists only while the copy is on. */
class SyncJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = (application as HealthApp).read(background = true).also { it.invokeOnCompletion { jobFinished(params, false) } }
        return true
    }

    /** Android wants the time back; the reading goes on as long as the app lives, and the rest waits for the next time. */
    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1

        fun schedule(context: Context, on: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!on) return scheduler.cancel(ID)
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, SyncJob::class.java)).setPeriodic(HOUR).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }
    }
}
