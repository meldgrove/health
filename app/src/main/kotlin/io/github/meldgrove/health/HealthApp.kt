package io.github.meldgrove.health

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.pickSource
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the screens show, worked out once per change. */
class Snapshot(
    val today: LocalDate,
    val nights: Map<LocalDate, Night>,
    val days: Map<Measure, Map<LocalDate, DayValue>>,
    val activities: List<Activity>,
    val moreActivities: Boolean,
    /** Heart rate from [chartFrom] until now. */
    val chartFrom: Long,
    val heartRate: List<Sample>,
) {
    val values: Map<Measure, Map<LocalDate, Double>> = days.mapValues { (_, all) -> all.mapValues { it.value.value } }
    val empty = nights.isEmpty() && activities.isEmpty() && heartRate.isEmpty() && days.values.all { it.isEmpty() }
}

class Activity(val source: String, val session: Session, val heartRate: List<Sample>)

class HealthApp : Application() {
    val store by lazy { Store(this) }
    val healthConnect by lazy { HealthConnect(this, store) }
    val openScale by lazy { OpenScale(this, store) }
    val sync by lazy { Sync(this, store) }
    private val settings by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Null until the database has answered. */
    var snapshot by mutableStateOf<Snapshot?>(null)
        private set
    var reading by mutableStateOf(false)
        private set

    /** Counts up whenever something may have changed, so screens ask for access and errors again. */
    val changes = MutableStateFlow(0)

    var zones by mutableStateOf(Zones(Zones.DEFAULT))
        private set

    override fun onCreate() {
        super.onCreate()
        zones = Zones(settings.getInt("highest_heart_rate", Zones.DEFAULT))
        scope.launch { changes.collectLatest { snapshot = withContext(Dispatchers.IO) { load() } } }
    }

    fun setHighestHeartRate(bpm: Int) {
        zones = Zones(bpm.coerceIn(120, 230))
        settings.edit { putInt("highest_heart_rate", zones.highest) }
    }

    private var work: Job? = null

    /**
     * Reads what is new and sends it if the copy is on. Runs once at a time and
     * goes on when the app is left. In the [background], Health Connect needs a
     * permission of its own.
     */
    fun read(background: Boolean = false): Job {
        changes.value++
        work?.takeIf { it.isActive }?.let { return it }
        reading = true
        return scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    openScale.read()
                    if (!background || healthConnect.allowed(HealthConnect.BACKGROUND)) healthConnect.read { changes.value++ }
                }
                reading = false
                changes.value++
                withContext(Dispatchers.IO) { sync.send(zones.highest) { changes.value++ } }
            } finally {
                reading = false
                changes.value++
            }
        }.also { work = it }
    }

    fun turnSyncOn(mailbox: Mailbox) {
        scope.launch {
            withContext(Dispatchers.IO) { sync.turnOn(mailbox) }
            work?.join()
            read()
        }
    }

    fun turnSyncOff() {
        sync.turnOff()
        changes.value++
    }

    /** Deletes something the person no longer wants to see. */
    fun delete(work: Store.() -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { store.work() }
            changes.value++
        }
    }

    private fun load(): Snapshot {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val since = today.minusDays(2 * 364L + 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val nights = Night.of(store.sessions(SessionType.SLEEP, since))
        val days = Measure.entries.associateWith { measure ->
            measure.metric?.let { pickSource(store.days(it, since)) }
                ?: nights.mapValues { (day, night) -> DayValue(day, night.source, night.asleep.toDouble()) }
        }
        val activities = store.sessions(SessionType.ACTIVITY, since, ACTIVITIES + 1)
        // From 22:00 the evening before, or earlier for an early night.
        val evening = today.atStartOfDay(zone).toInstant().toEpochMilli() - 2 * HOUR
        val from = minOf(evening, nights[today]?.start ?: evening)
        return Snapshot(
            today, nights, days,
            activities.take(ACTIVITIES).map { (source, it) -> Activity(source, it, store.heartRate(it.start, it.end)) }, activities.size > ACTIVITIES,
            from, store.heartRate(from, System.currentTimeMillis()),
        )
    }

    private companion object {
        const val ACTIVITIES = 50
    }
}
