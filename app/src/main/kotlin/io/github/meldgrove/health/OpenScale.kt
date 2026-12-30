package io.github.meldgrove.health

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.meldgrove.health.core.BodyMeasurement
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import java.time.Instant
import java.time.ZoneId

/** Copies the measurements from the openScale app into the [store], muscle included. */
class OpenScale(private val context: Context, private val store: Store) {
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val installed: Boolean
        get() = try {
            context.packageManager.getPackageInfo(OPEN_SCALE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    val allowed get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Several people can share a scale. The first one, unless another is chosen. */
    var person: Long
        get() = settings.getLong("openscale_person", -1)
        set(value) = settings.edit { putLong("openscale_person", value) }

    @Volatile var people: List<Person> = emptyList()
        private set

    fun read() {
        if (!installed || !allowed) return
        val error = try {
            people = query("users") { Person(getLong(column("_ID")), getString(column("username"))) }
            val before = store.person()
            // Who that is now: after openScale was reset, the numbers start again, and the name says more.
            val same = people.find { it == before } ?: people.find { it.name == before?.name } ?: people.find { it.id == before?.id }
            val chosen = same.takeIf { person == before?.id } ?: people.find { it.id == person } ?: same ?: people.firstOrNull()
            if (chosen != null) {
                val measurements = query("measurements/${chosen.id}") { measurement() }
                person = chosen.id
                store.setPerson(chosen, same = before == null || chosen == same)
                store.put(measurements)
            }
            null
        } catch (_: OldVersion) {
            "openScale is too old. Please update it."
        } catch (e: RuntimeException) {
            // Whatever goes wrong inside openScale arrives here as an unchecked exception.
            e.message ?: e.javaClass.simpleName
        }
        store.save(OPEN_SCALE, Progress(null, System.currentTimeMillis(), true, error))
    }

    private fun Cursor.measurement(): Record {
        val body = getString(column("values_json"))?.let(BodyMeasurement::parse) ?: throw OldVersion()
        val time = getLong(column("datetime"))
        // openScale names no time zone, so the phone's own one has to do.
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
        val samples = listOf(Metric.WEIGHT to body.weightKg, Metric.BODY_FAT to body.fatPercent, Metric.MUSCLE to body.musclePercent)
            .mapNotNull { (metric, value) -> value?.let { Sample(metric, time, time, offset, it) } }
        // Not by openScale's own number: those start again when it is reset.
        return Record(OPEN_SCALE, time.toString(), samples)
    }

    private fun <T> query(path: String, row: Cursor.() -> T): List<T> {
        val cursor = context.contentResolver.query("content://$OPEN_SCALE.provider/$path".toUri(), null, null, null, null)
            ?: error("openScale gave no answer")
        return cursor.use { buildList { while (it.moveToNext()) add(it.row()) } }
    }

    private fun Cursor.column(name: String): Int = getColumnIndex(name).also { if (it < 0) throw OldVersion() }

    private class OldVersion : Exception()

    companion object {
        const val PERMISSION = "$OPEN_SCALE.READ_WRITE_DATA"
    }
}
