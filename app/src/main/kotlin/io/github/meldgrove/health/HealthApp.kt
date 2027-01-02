package io.github.meldgrove.health

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.meldgrove.health.core.Answers
import io.github.meldgrove.health.core.Asked
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.Change
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.EffortTimes
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Journal
import io.github.meldgrove.health.core.Kept
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Marks
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Recovery
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.Shape
import io.github.meldgrove.health.core.SleepParts
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.StepTimes
import io.github.meldgrove.health.core.Tiles
import io.github.meldgrove.health.core.Trend
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.Vital
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.heartRateSource
import io.github.meldgrove.health.core.runs
import io.github.meldgrove.health.core.state
import io.github.meldgrove.health.core.unusual
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Everything the screens show, worked out once per change. */
class Snapshot(
    val today: LocalDate,
    /** Older values than from this day are there, but not read yet; see [HealthApp.readAll]. Null: everything is read. */
    val since: LocalDate?,
    val nights: Map<LocalDate, Night>,
    val days: Map<Measure, Map<LocalDate, DayValue>>,
    /** What has values at all, even if none could be worked out for a day yet. */
    private val arrived: Set<Measure>,
    /** Newest first. */
    val bloodPressure: List<BloodPressure>,
    /** Null without steps today. */
    val steps: StepTimes?,
    /** What each sleep score is made of. */
    val sleep: Map<LocalDate, SleepParts>,
    val effort: EffortTimes,
    /** The newest ones, and none that is older than two years unless it is the newest. */
    val activities: List<Activity>,
    /** All of them with their recordings, the newest first. */
    val workouts: List<List<Pair<String, Session>>>,
    /** Heart rate from [chartFrom] until now. */
    val chartFrom: Long,
    val heartRate: List<Sample>,
    val order: Order,
    private val answers: Answers,
    /** What the values from height and tape are made of. */
    val shape: Shape,
) {
    val values: Map<Measure, Map<LocalDate, Double>> = days.mapValues { (_, all) -> all.mapValues { it.value.value } }

    /** Which device measured each day, for what is compared. Time that somebody spent is the same on all of them. The recovery comes from two. */
    val sources: Map<Measure, Map<LocalDate, String>> = days.filterKeys { !it.sessions }.mapValues { (measure, all) ->
        all.mapValues { (day, it) -> if (measure == Measure.RECOVERY) "${it.source} ${days.getValue(Measure.RESTING)[day]?.source}" else it.source }
    }
    val empty = nights.isEmpty() && activities.isEmpty() && heartRate.isEmpty() && arrived.isEmpty()

    /** Leaves out what is optional and never had a value. */
    fun shown(measures: List<Measure>) = measures.filter { !it.optional || it in arrived }

    val check = DayCheck(values, today, steps, effort, sources)

    /** How many nights the recovery has to compare with. */
    val recoveryNights = Recovery.nights(days.getValue(Measure.HRV), days.getValue(Measure.RESTING), today)

    /** Those that any device has ever measured. */
    val vitals: List<VitalNow> = Vital.entries.filter { it.measure in arrived }.map { vital ->
        val value = check.value(vital.measure)
        val range = Vital.range(values.getValue(vital.measure), today, sources[vital.measure])
        VitalNow(vital, value, range, value != null && range?.state(vital.measure, value) == vital.strain)
    }

    /** When a value was measured last, up to a [day]. */
    fun newest(measure: Measure, day: LocalDate = today): LocalDate? = values.getValue(measure).keys.filter { it <= day }.maxOrNull()

    /** The first day with a value, as far as it is read. */
    fun first(measure: Measure): LocalDate? = if (measure == Measure.BLOOD_PRESSURE) bloodPressure.minOfOrNull { it.day } else values.getValue(measure).keys.minOrNull()

    /**
     * Whether all values are read that a [period] up to [end] needs, or the single night of [end] without a period. If not, see [HealthApp.readAll].
     * That is also the period that it is compared with and the calendar below, and before these what was usual, which skin temperature
     * and scores are worked out from.
     */
    fun reads(measure: Measure, end: LocalDate, period: Period? = null): Boolean {
        if (since == null) return true
        if (period == Period.ALL) return false
        // Today is as far as it always was: nothing waits there.
        if (end == today) return true
        // Without a value up to this day, only the older ones tell whether there is any.
        if (first(measure)?.let { it <= end } != true) return false
        val shown = if (period == null) end.minusDays(Usual.DAYS) else minOf(period.start(end).minusDays(period.days.toLong()), end.minusDays(CALENDAR))
        return shown.minusDays(Usual.DAYS) >= since
    }

    /** How many of the last [days] nights are left out of these. */
    fun unusual(days: Long) = answers.unusual.count { it > today.minusDays(days) && it <= today }

    /** [heartRate] without lines across its gaps. */
    val heartRateRuns by lazy { runs(heartRate) }

    private val trends = mutableMapOf<Triple<Measure, Period, LocalDate>, Trend>()

    /** Each is worked out once, also if several parts of a page show it. */
    fun trend(measure: Measure, period: Period, end: LocalDate = today): Trend = trends.getOrPut(Triple(measure, period, end)) {
        Trend.of(values.getValue(measure), period, today, measure.running, measure.enough(period), sources[measure], end)
    }

    /** The newest heart rate of today, not one from the evening before. */
    val pulse = heartRate.lastOrNull()?.takeIf { dayOf(it.start, it.offset) == today }
}

/** What the values of many nights say together. */
class Insights(val findings: List<Finding>, val changes: List<Change>, val marks: List<Marks>) {
    /** The largest difference first. */
    val clear = findings.filter { it.clear.isNotEmpty() }.sortedByDescending { it.strength }
}

/**
 * A workout, or one of its recordings alone. [others]: the same workout as other sources recorded it.
 * [heartRateSource]: null without heart rate. [chosen]: what the person says it was, instead of its source.
 */
class Activity(val source: String, val session: Session, val heartRate: List<Sample>, val heartRateSource: String?, val chosen: Sport?, val others: List<Activity> = emptyList()) {
    val recordings: List<Activity> get() = listOf(this) + others
    val name get() = chosen?.title ?: session.title
    val strength get() = Sport.OF_STRENGTH.any { it == chosen || chosen == null && it.title == session.title }
}

class HealthApp : Application() {
    val store by lazy { Store(this) }
    val snapshots by lazy { Snapshots(store) }
    val healthConnect by lazy { HealthConnect(this, store) }
    val openScale by lazy { OpenScale(this, store) }
    val sync by lazy { Sync(this, store) }
    val zepp by lazy { ZeppImport(this) }
    val apple by lazy { AppleImport(this) }
    val restore by lazy { RestoreImport(this) }
    private val settings by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val orders by lazy { getSharedPreferences("order", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The link of a mailbox. Anyone can make such a link, so nothing happens before the person agrees. */
    var offered by mutableStateOf<Offer?>(null)

    /** Null until the database has answered. */
    var snapshot by mutableStateOf<Snapshot?>(null)
        private set

    /** Null until the [snapshot] has all days. */
    var insights by mutableStateOf<Insights?>(null)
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
        // The sleep somebody needs had a place of its own before there was a profile.
        profile = settings.getString("profile", null)?.let(Profile::decode) ?: Profile(sleepNeed = settings.getLong("sleep_need", 0).takeIf { it > 0 })
        tiles = settings.getString("tiles", null)?.let(Tiles::decode) ?: Tiles.DEFAULT
        asked = Asked.decode(settings.getString("asked", "")!!)
        kept = Kept.decode(settings.getString("kept", "")!!)
        settings.getString("journal", null)?.let { journal = Journal.decode(it) }
        journalDone = settings.getLong("journal_done", 0).takeIf { it > 0 }?.let(LocalDate::ofEpochDay)
        sync.restoreJob()
        scope.launch {
            var shown: Any? = null
            // One after the other: what is worked out is shown, also if something has changed meanwhile.
            changes.collect {
                val basis = basis()
                val now = Triple(basis, store.version, again)
                if (now == shown) return@collect
                // Before the first screen, which waits with the values until the journal is answered.
                answers = withContext(Dispatchers.IO) { store.answers() }
                // Two years of heart rate take a moment until they are packed, and Today does not need them.
                val quick = snapshot != null || withContext(Dispatchers.IO) { store.packed(LocalDate.now()) }
                if (!quick) snapshot = withContext(Dispatchers.IO) { snapshots.of(basis, answers, quick = true) }
                val all = withContext(Dispatchers.IO) { snapshots.of(basis, answers) }
                if (snapshot == null) snapshot = all
                val found = withContext(Dispatchers.Default) { Insights(Finding.of(all.days, answers, all.today), Change.of(all.days, all.today), Marks.of(all.days, answers, all.today)) }
                // Together, so that they never show next to other nights than their own.
                snapshot = all
                insights = found
                shown = now
                pack(all.today)
            }
        }
    }

    private var packing: Job? = null

    /** One after the other, because values can arrive while it goes on. Not waited for: an import can keep the database busy for minutes. */
    private fun pack(today: LocalDate) {
        val before = packing
        packing = scope.launch(Dispatchers.IO) {
            before?.join()
            try {
                store.pack(today)
            } catch (_: SQLiteException) {
                // Such as no space left. The single values are still there, only slower to read.
            }
        }
    }

    private fun basis() = Basis(LocalDate.now(), ZoneId.systemDefault(), zones, profile, orders.all.keys.associateWith(::ownOrder), everything)

    /** Counts up when reading is done: by then it is later, which some texts and values of today depend on. */
    private var again = 0

    /** Whether somebody wants to see older values than those of two years. */
    @Volatile private var everything = false

    /** Reads the older values too, until the app is closed. Only when somebody looks at them, because many years take a moment. */
    fun readAll() {
        if (everything) return
        everything = true
        changes.value++
    }

    /** The tiles on Today as the person arranged them. */
    var tiles by mutableStateOf(Tiles.DEFAULT)
        private set

    fun arrange(tiles: Tiles) {
        if (tiles == this.tiles) return
        this.tiles = tiles
        settings.edit { putString("tiles", tiles.encode()) }
    }

    /** The questions about the nights that the person wants to come back to. */
    var kept by mutableStateOf(Kept())
        private set

    fun keep(kept: Kept) {
        this.kept = kept
        settings.edit { putString("kept", kept.encode()) }
    }

    /** What the person wants to be asked for. */
    var asked by mutableStateOf(Asked())
        private set

    fun ask(asked: Asked) {
        this.asked = asked
        settings.edit { putString("asked", asked.encode()) }
    }

    /**
     * Stores what was typed for a [day] and sends it, because it exists nowhere
     * else. A day in the past gets its noon.
     */
    fun type(day: LocalDate, values: Map<Metric, Double?>) {
        keep { typeOn(day, values) }
    }

    private fun Store.typeOn(day: LocalDate, values: Map<Metric, Double?>) {
        val zone = ZoneId.systemDefault()
        val time = if (day == LocalDate.now()) Instant.now() else day.atTime(12, 0).atZone(zone).toInstant()
        type(day, time.toEpochMilli(), zone.rules.getOffset(time).totalSeconds, values)
    }

    /** What the journal asks. */
    var journal by mutableStateOf(Journal())
        private set

    var answers by mutableStateOf<Answers>(emptyMap())
        private set

    /** The last day on which the person saved or skipped what Today asked. */
    var journalDone by mutableStateOf<LocalDate?>(null)
        private set

    fun set(journal: Journal) {
        this.journal = journal
        settings.edit { putString("journal", journal.encode()) }
    }

    fun finishJournal(day: LocalDate) {
        journalDone = day
        settings.edit { putLong("journal_done", day.toEpochDay()) }
    }

    /** Stores answers by the day they are about, and sends them like all that was typed. Null deletes one. */
    fun answer(days: Map<LocalDate, Map<Metric, Double?>>) = keep { for ((day, values) in days) typeOn(day, values) }

    /** Stores and sends what kind of activity it was. Null: what its source says. */
    fun choose(activity: Activity, sport: Sport?) = keep { choose(activity.recordings.map { it.session }, sport) }

    /** Changes something stored, then sends it. */
    fun keep(entry: Store.() -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { store.entry() }
            changes.value++
            work?.join()
            read()
        }
    }

    /** From the copy, unless the person has already set it on this phone. */
    fun restoreHighestHeartRate(bpm: Int) {
        if ("highest_heart_rate" !in settings) setHighestHeartRate(bpm)
    }

    /** The same for what the person has put first, by type. */
    fun restoreFirst(sources: Map<String, String>) = orders.edit { for ((type, source) in sources) if (type !in orders) putString(type, JSONArray(listOf(source)).toString()) }

    fun setHighestHeartRate(bpm: Int) {
        zones = Zones(bpm.coerceIn(120, 230))
        settings.edit { putInt("highest_heart_rate", zones.highest) }
        changes.value++
    }

    var profile by mutableStateOf(Profile())
        private set

    fun tell(profile: Profile) {
        this.profile = profile
        settings.edit { putString("profile", profile.json().toString()) }
        changes.value++
    }

    /** How long the person needs to sleep, in milliseconds. */
    val sleepNeed get() = SleepParts.need(profile)

    fun needSleep(time: Long) = tell(profile.copy(sleepNeed = time.coerceIn(SleepParts.NEEDS)))

    private var work: Job? = null

    /**
     * Reads what is new and sends it if the copy is on. Runs once at a time and
     * goes on when the app is left. In the [background], Health Connect needs a
     * permission of its own.
     */
    fun read(background: Boolean = false): Job {
        // While the last one is only sending, nothing else counts up.
        if (work?.isActive == true && !reading) again++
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
                again++
                changes.value++
                withContext(Dispatchers.IO) { copied { bpm, profile, order -> sync.send(bpm, profile, order) { changes.value++ } } }
            } finally {
                reading = false
                changes.value++
            }
        }.also { work = it }
    }

    /** With what goes into the copy next to the values. */
    private fun <T> copied(use: (Int?, Profile?, Order) -> T): T =
        use(settings.getInt("highest_heart_rate", 0).takeIf { it > 0 }, profile.takeIf { it != Profile() || "profile" in settings }, snapshots.order(basis()))

    /** Whether something still has to be sent. */
    fun unsent(): Boolean = copied(sync::unsent)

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

    /** Deletes something the person no longer wants to see, also from the copy. */
    fun delete(work: Store.() -> Unit) = keep(work)

    /** Deletes one recording of a workout. The others stay, and so does what the person said it was. */
    fun delete(workout: Activity, recording: Activity) = delete {
        delete(recording.source, recording.session, workout.recordings.filter { it !== recording }.map { it.session }, workout.chosen)
    }

    /** What the person has put first for a type, the last choice first. Empty: nothing. */
    fun ownOrder(type: String): List<String> = orders.getString(type, null)?.let(::JSONArray)?.let { list -> List(list.length(), list::getString) }.orEmpty()

    /** From now on this source counts first for a type, on past days too. Null: the app decides again. */
    fun putFirst(type: String, source: String?) {
        orders.edit { if (source == null) remove(type) else putString(type, JSONArray((listOf(source) + ownOrder(type)).distinct()).toString()) }
        // The server gets it with the next package.
        keep {}
    }
}
