package io.github.meldgrove.health

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteRawStatement
import io.github.meldgrove.health.core.StepSums
import io.github.meldgrove.health.core.heartRateByTime
import io.github.meldgrove.health.core.heartRateOfDay
import io.github.meldgrove.health.core.Answers
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.Combined
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.Detail
import io.github.meldgrove.health.core.FileProblem
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Journal
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Question
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Sheet
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.SlotValue
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.Workout
import io.github.meldgrove.health.core.appOf
import io.github.meldgrove.health.core.covers
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.decodeStages
import io.github.meldgrove.health.core.during
import io.github.meldgrove.health.core.encode
import io.github.meldgrove.health.core.meant
import io.github.meldgrove.health.core.nightly
import io.github.meldgrove.health.core.often
import io.github.meldgrove.health.core.packed
import io.github.meldgrove.health.core.unpacked
import io.github.meldgrove.health.core.workouts
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Where reading one type continues. [history]: whether data older than 30 days was allowed.
 * [again]: whether an update of this app needs everything read once more.
 */
data class Progress(val token: String?, val readAt: Long, val history: Boolean, val error: String?, val again: Boolean = false)

/** What one source has delivered of one type. */
data class Delivered(val source: String, val count: Int, val newest: Long)

/** What one source measured of the body at one time. */
data class Measurement(val source: String, val time: Long, val offset: Int, val values: Map<Metric, Double>)

/** A person in openScale. */
data class Person(val id: Long, val name: String) {
    /** Who this is in openScale now. After a reset the numbers start again, so the name says more. */
    fun among(people: List<Person>): Person? = people.find { it == this } ?: people.find { it.name == name } ?: people.find { it.id == id }

    /** "1 Ada", for the database and the copy. */
    val text get() = "$id $name"

    companion object {
        fun of(text: String): Person? = text.substringBefore(' ').toLongOrNull()?.let { Person(it, text.substringAfter(' ')) }
    }
}

/** A sheet that may have to be sent. [mark] changes when something on it changes again. */
class Waiting internal constructor(val sheet: Sheet, internal val mark: Long, internal val kind: Long, internal val type: Long)

/** The database. How and why: docs/storage.md. A null [name] keeps it in memory, for tests. */
class Store(context: Context, name: String? = "health.db") : SQLiteOpenHelper(context, name, null, 6) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.run(SCHEMA)
        db.prepareSending()
        db.preparePacking()
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("ALTER TABLE record ADD COLUMN state INTEGER NOT NULL DEFAULT $LIVE")
            db.execSQL("ALTER TABLE source ADD COLUMN person TEXT")
            // openScale's records went by its own numbers, which start again when it is reset.
            db.execSQL(
                "UPDATE OR IGNORE record SET record_id = (SELECT start FROM sample WHERE record = record.id LIMIT 1) " +
                    "WHERE source = (SELECT id FROM source WHERE name = ?)",
                arrayOf(OPEN_SCALE),
            )
            // Version 1 lost records that were deleted and written again. As if access to
            // past data were new, everything is read once more.
            db.execSQL("UPDATE progress SET history = 0")
        }
        if (old < 3) db.prepareSending()
        if (old < 4) {
            // The devices are not known yet. Reading everything once more tells them, and puts each record under its device.
            db.execSQL("ALTER TABLE progress ADD COLUMN again INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE progress SET again = 1")
        }
        if (old < 5) {
            db.execSQL("ALTER TABLE record ADD COLUMN version INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE session ADD COLUMN start_offset_s INTEGER")
            db.startOffsets(ZoneId.systemDefault())
            // Health Connect knows the time zone at the start of each night, also after a trip.
            db.execSQL("UPDATE progress SET again = 1 WHERE path = 'SLEEP'")
        }
        if (old < 6) db.preparePacking()
    }

    /** For nights that no file or Health Connect brings again: where the clocks were changed at home, the start had another offset. */
    private fun SQLiteDatabase.startOffsets(zone: ZoneId) {
        fun offset(time: Long) = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
        for ((record, start, end, offset) in rows("SELECT record, start, end, offset_s FROM session WHERE type = ?", SessionType.SLEEP.id) { (0..3).map(::getLong) }) {
            if (offset(end).toLong() != offset || offset(start).toLong() == offset) continue
            execSQL("UPDATE session SET start_offset_s = ? WHERE record = ?", arrayOf<Any>(offset(start), record))
            execSQL("INSERT OR REPLACE INTO waiting (kind, type, source, day) SELECT 1, type, name, start / $DAY FROM session $FROM_SOURCE WHERE record = ?", arrayOf<Any>(record))
        }
    }

    private fun SQLiteDatabase.run(statements: String) = statements.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(::execSQL)

    /** Triggers, so no way of changing a value can be forgotten. */
    private fun SQLiteDatabase.prepareSending() {
        run(OUTGOING)
        val insert = "INSERT OR REPLACE INTO waiting (kind, type, source, day)"
        for ((table, kind) in TABLES) {
            for ((event, row) in listOf("INSERT" to "new", "DELETE" to "old")) execSQL(
                "CREATE TRIGGER ${table}_$event AFTER $event ON $table BEGIN " +
                    "$insert SELECT $kind, $row.type, name, $row.start / $DAY FROM source WHERE id = $row.source AND $SHOWN; END",
            )
            // Another person: what was there under this name goes, and what gets it comes.
            for (row in listOf("old", "new")) execSQL(
                "CREATE TRIGGER source_${table}_$row AFTER UPDATE OF name ON source WHEN $row.$SHOWN BEGIN " +
                    "$insert SELECT DISTINCT $kind, type, $row.name, start / $DAY FROM $table WHERE source = new.id; END",
            )
        }
    }

    /** Triggers here too: a day whose readings change is no longer packed, nor are the ones after it. What is deleted is gone there as well. */
    private fun SQLiteDatabase.preparePacking() {
        run(PACKED)
        for ((event, row) in listOf("INSERT" to "new", "DELETE" to "old")) {
            // See [earliest]. One less, because SQLite rounds days before 1970 up.
            val day = "(($row.start - ${ZONES * HOUR}) / $DAY - 1)"
            execSQL(
                "CREATE TRIGGER packed_$event AFTER $event ON sample WHEN $row.type IN (${PACKABLE.ids()}) BEGIN " +
                    "UPDATE packed_until SET day = $day WHERE type = $row.type AND day > $day; DELETE FROM packed WHERE type = $row.type AND day >= $day; END",
            )
        }
    }

    /** Counts up after each change of what the screens show. */
    val version get() = versions.get()
    private val versions = AtomicInteger()

    /** Whether the transaction that is open changes it. Only one can write at a time. */
    private var changed = false

    /**
     * Stores records, replacing earlier versions of the same ones, but never a newer one. What was
     * deleted in this app stays away.
     */
    fun put(records: List<Record>) {
        if (records.isNotEmpty()) inTransaction(counts = false) { db ->
            // openScale hands over all of its list each time.
            if (records.all { db.has(it) }) return@inTransaction
            db.put(records)
            changed = true
        }
    }

    private fun SQLiteDatabase.put(records: List<Record>) {
        val db = this
        val restored = db.rows("SELECT 1 FROM record WHERE record_id > '$RESTORED ' AND record_id < '$RESTORED!' AND state = $GONE LIMIT 1") { true }.any()
        // First the values from before go, of all of these, or they would still seem to cover something.
        val taken = mutableMapOf<Long, Pair<Long, Record>>()
        // Only for these there is something to compare with. Looking at every stretch of an import takes minutes.
        val withGone = db.rows("SELECT DISTINCT source FROM record WHERE state = $GONE") { getLong(0) }.toSet()
        for (record in records) {
            val source = db.idOf("SELECT id FROM source WHERE name = ?", "INSERT INTO source (name) VALUES (?)", record.source)
            // Under another device of the same app it is still the same record: also those from before this app knew devices.
            val id = db.rows(
                "SELECT record.id FROM record JOIN source ON source.id = record.source WHERE record_id = ? AND $SAME_APP", record.recordId, *sameApp(record.source),
            ) { getLong(0) }.firstOrNull() ?: db.idOf(
                "SELECT id FROM record WHERE record_id = ? AND source = ?", "INSERT INTO record (record_id, source) VALUES (?, ?)", record.recordId, source,
            )
            val (state, version) = db.rows("SELECT state, version FROM record WHERE id = ?", id) { getInt(0) to getLong(1) }.single()
            if (state == DELETED || version > record.version) continue
            if (db.deletedRestored(record, source)) {
                taken.remove(id)
                db.forget(listOf(id))
                continue
            }
            db.execSQL("UPDATE record SET state = $LIVE, source = ?, version = ? WHERE id = ? AND (state != $LIVE OR source != ? OR version != ?)", arrayOf<Any>(source, record.version, id, source, record.version))
            db.clear(id)
            taken[id] = source to record
        }
        val arriving = if (restored) taken.values.groupBy({ it.first }, { it.second }).mapValues { (_, own) -> own.flatMap { it.stretches } } else emptyMap()
        for ((id, its) in taken) {
            val (source, record) = its
            val rest = if (restored) db.replaceRestored(record, source, arriving.getValue(source)) else emptySet()
            for (it in record.samples) if (it.metric.id to it.start !in rest) db.execSQL(
                "INSERT OR REPLACE INTO sample VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(it.metric.id, it.start, source, it.end, it.offset, it.value, id),
            )
            for (it in record.sessions) db.execSQL(
                "INSERT OR REPLACE INTO session VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(id, it.type.id, source, it.start, it.end, it.offset, it.title, it.stages.encode(it.start), it.startOffset.takeIf { start -> start != it.offset }),
            )
            if (source in withGone) for (it in db.overlapping(id, GONE)) db.drop(it)
        }
    }

    /**
     * Whether storing it would change nothing: it is here exactly like this, or stays away. Only for a few measurements,
     * what has more is stored again just as fast. One that is also here from the copy, or was deleted by its source, has to be looked at.
     */
    private fun SQLiteDatabase.has(record: Record): Boolean {
        if (record.sessions.isNotEmpty() || record.samples.size !in 1..FEW || record.samples.any { it.metric in STRETCHES }) return false
        val (id, source, state, version) = rows(
            "SELECT record.id, source, state, version FROM record JOIN source ON source.id = record.source WHERE record_id = ? AND $SAME_APP", record.recordId, *sameApp(record.source),
        ) { (0..3).map(::getLong) }.firstOrNull() ?: return false
        if (state == DELETED.toLong() || version > record.version) return true
        return state == LIVE.toLong() && version == record.version && rows("SELECT 1 FROM source WHERE id = ? AND name = ?", source, record.source) { true }.any() &&
            rows("SELECT type, start, end, offset_s, value FROM sample WHERE record = ?", id) { listOf(getInt(0), getLong(1), getLong(2), getInt(3), getDouble(4)) }.toSet() ==
            record.samples.map { listOf<Any>(it.metric.id, it.start, it.end, it.offset, it.value) }.toSet() &&
            rows("SELECT 1 FROM session WHERE record = ?", id) { true }.isEmpty()
    }

    /**
     * Values from the copy go as soon as what their source delivers covers their time, with what is [arriving] now. Until then both
     * stay: a part must not take the place of the whole, and shared time counts once. Returns the type and start of those that
     * stay, because only one value can begin at the same time.
     */
    private fun SQLiteDatabase.replaceRestored(record: Record, source: Long, arriving: List<Stretch>): Set<Pair<Int, Long>> {
        val stay = mutableSetOf<Pair<Int, Long>>()
        for ((table, type, time) in record.stretches) {
            fun during(from: Long, to: Long, which: String) = rows(
                "SELECT mine.start, mine.end, record FROM $table mine JOIN record ON record.id = record WHERE mine.type = ? AND mine.source = ? AND start < ? AND end > ? AND start > ? AND $which",
                type, source, to, from, from - 48 * HOUR,
            ) { Triple(getLong(0), getLong(1), getLong(2)) }
            for ((start, end, restored) in during(time.first, time.second, "state = $GONE AND record_id LIKE '$RESTORED %'")) {
                val here = during(start, end, "state = $LIVE").map { it.first to it.second } + arriving.filter { it.table == table && it.type == type }.map { it.time }
                if (covers(here, start, end)) drop(restored) else if (table == "sample") stay += type to start
            }
        }
        return stay
    }

    /** What this record has for stretches of time: in which table, of which type, from when to when. */
    private val Record.stretches get() = samples.filter { it.metric in STRETCHES }.map { Stretch("sample", it.metric.id, it.start to it.end) } +
        sessions.filter { it.type != SessionType.ACTIVITY }.map { Stretch("session", it.type.id, it.start to it.end) }

    private data class Stretch(val table: String, val type: Int, val time: Pair<Long, Long>)

    /** Whether the person has deleted the same after it came back from the copy, under the name it had there. */
    private fun SQLiteDatabase.deletedRestored(record: Record, source: Long): Boolean =
        (record.samples.filter { it.metric in DELETABLE }.map { restoredName(Sheet.typeOf(it.metric), it.start, it.end) } +
            record.sessions.map { restoredName(Sheet.typeOf(it.type), it.start, it.end) })
            .any { name -> rows("SELECT 1 FROM record WHERE record_id = ? AND source = ? AND state = $DELETED", name, source) { true }.any() }

    /**
     * Brings back sheets from the copy. What is already here stays as it is. The rest counts as if its source
     * had deleted it: kept, until the source delivers the same again; see [put]. Returns how many values are new.
     * [person]: whose openScale's measurements in there are. Next to those of somebody else they are put aside; see [setPerson].
     */
    fun restore(sheets: List<Sheet>, person: Person? = null): Int = inTransaction { db ->
        val here = person()
        val scale = if (person == null || here == null || here.name == person.name) OPEN_SCALE else aside(person)
        sheets.sumOf { db.restore(it, if (it.source == OPEN_SCALE) scale else it.source) }.also {
            if (person != null) db.execSQL("UPDATE source SET person = ? WHERE name = ? AND person IS NULL", arrayOf(person.text, scale))
        }
    }

    /** [to]: the source it goes to. */
    private fun SQLiteDatabase.restore(sheet: Sheet, to: String): Int {
        val metric = Metric.entries.find { Sheet.typeOf(it) == sheet.type }
        val session = SessionType.entries.find { Sheet.typeOf(it) == sheet.type }
        val type = metric?.id ?: session?.id ?: throw FileProblem("This file is from a newer version of the app. Update the app first.")
        val source = idOf("SELECT id FROM source WHERE name = ?", "INSERT INTO source (name) VALUES (?)", to)
        fun record(name: String): Long? = rows("SELECT id FROM record WHERE record_id = ? AND source = ?", name, source) { getLong(0) }.firstOrNull()
        fun add(name: String, state: Int): Long {
            execSQL("INSERT INTO record (record_id, source, state) VALUES (?, ?, ?)", arrayOf<Any>(name, source, state))
            return rows("SELECT last_insert_rowid()") { getLong(0) }.single()
        }
        fun store(it: Sheet.Number, record: Long): Int {
            execSQL("INSERT OR IGNORE INTO sample VALUES (?, ?, ?, ?, ?, ?, ?)", arrayOf<Any>(type, it.start, source, it.end, it.offset, it.value, record))
            return rows("SELECT changes()") { getInt(0) }.single()
        }
        // Many values at single moments, which nobody deletes one by one, share a record.
        if (metric != null && metric !in SINGLE && sheet.source != TYPED) {
            val name = "$RESTORED ${sheet.type} ${sheet.day}"
            val id = record(name) ?: add(name, GONE)
            return sheet.rows.sumOf { store(it as Sheet.Number, id) }
        }
        // What covers the same time, with other limits, says the same. A part of it does not.
        val own = if (sheet.source == TYPED || metric != null && metric !in STRETCHES) emptyList() else rows(
            "SELECT start, end FROM ${if (metric == null) "session" else "sample"} AS mine JOIN record ON record.id = record " +
                "WHERE type = ? AND start >= ? AND start < ? AND mine.source = ? AND record_id NOT LIKE '$RESTORED %'",
            type, (sheet.day - 2) * DAY, (sheet.day + 2) * DAY, source,
        ) { getLong(0) to getLong(1) }
        // Also if nothing of it is stored: the server has to learn that this day is empty here.
        execSQL("INSERT OR REPLACE INTO waiting (kind, type, source, day) VALUES (?, ?, ?, ?)", arrayOf<Any>(if (metric == null) 1 else 0, type, sheet.source, sheet.day))
        return sheet.rows.sumOf { row ->
            val (start, end) = when (row) { is Sheet.Number -> row.start to row.end; is Sheet.Stretch -> row.start to row.end }
            val name = when {
                sheet.source != TYPED -> restoredName(sheet.type, start, end)
                metric == Metric.SPORT -> sportName(start)
                else -> typedName(metric!!, dayOf(start, (row as Sheet.Number).offset))
            }
            if (record(name) != null || if (session == SessionType.ACTIVITY) own.any { it.first < end && it.second > start } else end > start && covers(own, start, end)) return@sumOf 0
            // Only one of two can begin at the same time: the one that says more.
            if (metric in STRETCHES) execSQL("DELETE FROM sample WHERE type = ? AND start = ? AND source = ? AND end < ?", arrayOf<Any>(type, start, source, end))
            val id = add(name, if (sheet.source == TYPED) LIVE else GONE)
            when (row) {
                is Sheet.Number -> store(row, id)
                is Sheet.Stretch -> 1.also { execSQL("INSERT INTO session VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(id, type, source, start, end, row.offset, row.title, row.stages, row.startOffset)) }
            }
        }
    }

    /**
     * Stores what the person typed for a [day], one record per type and day: a new
     * number replaces the one before, and null deletes it.
     */
    fun type(day: LocalDate, time: Long, offset: Int, values: Map<Metric, Double?>) = inTransaction { db ->
        for ((metric, value) in values) db.type(typedName(metric, day), value?.let { Sample(metric, time, time, offset, it) })
    }

    /** Everything answered in the journal. */
    fun answers(): Answers = readableDatabase.rows(
        "SELECT type, (start / 1000 + offset_s) / 86400, value FROM sample $FROM_SOURCE WHERE name = ? AND type IN (${JOURNAL.ids()})", TYPED,
    ) { Triple(getInt(0), LocalDate.ofEpochDay(getLong(1)), getDouble(2)) }
        .groupBy({ (type) -> JOURNAL.first { it.id == type } }, { (_, day, value) -> day to value }).mapValues { it.value.toMap() }

    /** One record of what the person entered. Null deletes it. */
    private fun SQLiteDatabase.type(name: String, sample: Sample?) {
        val source = idOf("SELECT id FROM source WHERE name = ?", "INSERT INTO source (name) VALUES (?)", TYPED)
        val id = idOf("SELECT id FROM record WHERE record_id = ? AND source = ?", "INSERT INTO record (record_id, source) VALUES (?, ?)", name, source)
        if (sample == null) return drop(id)
        clear(id)
        execSQL("INSERT OR REPLACE INTO sample VALUES (?, ?, ?, ?, ?, ?, ?)", arrayOf<Any>(sample.metric.id, sample.start, source, sample.end, sample.offset, sample.value, id))
    }

    /**
     * What kind of activity it was, as the person says. It is kept with one of its
     * recordings, and what the sources say stays as it is. Null takes the choice back.
     */
    fun choose(recordings: List<Session>, sport: Sport?) = inTransaction { db ->
        for (it in recordings) if (db.isMeant(it)) db.choose(it, null)
        // Not in the place of what was said about another activity with the same start.
        if (sport != null) db.choose(recordings.find { db.saidAt(it.start) == null } ?: recordings.first(), sport)
    }

    /** The end of the activity with this start that the person said something about. */
    private fun SQLiteDatabase.saidAt(start: Long): Long? =
        rows("SELECT end FROM sample JOIN source ON source.id = source WHERE type = ? AND start = ? AND name = ?", Metric.SPORT.id, start, TYPED) { getLong(0) }.firstOrNull()

    /** Whether what the person said is about this activity; see [meant]. */
    private fun SQLiteDatabase.isMeant(activity: Session): Boolean = saidAt(activity.start)?.let { meant(it, endsAt(activity.start) + activity.end) } == activity.end

    private fun SQLiteDatabase.endsAt(start: Long): List<Long> =
        rows("SELECT end FROM session $FROM_SOURCE WHERE type = ? AND start = ?", SessionType.ACTIVITY.id, start) { getLong(0) }

    private fun SQLiteDatabase.choose(activity: Session, sport: Sport?) =
        type(sportName(activity.start), sport?.let { Sample(Metric.SPORT, activity.start, activity.end, activity.offset, it.id.toDouble()) })

    /** The choices of the person, by the start and end of the activity. */
    fun chosen(): Map<Pair<Long, Long>, Sport> = readableDatabase.let { db ->
        db.rows("SELECT start, end, value FROM sample $FROM_SOURCE WHERE type = ? AND name = ?", Metric.SPORT.id, TYPED) {
            Triple(getLong(0), getLong(1), Sport.entries.first { it.id == getInt(2) })
        }.associate { (start, end, sport) -> (start to meant(end, db.endsAt(start).ifEmpty { listOf(end) })) to sport }
    }

    /** Keeps what the source has deleted; see [corrected]. */
    fun gone(recordIds: List<String>) = if (recordIds.isEmpty()) Unit else inTransaction { db ->
        for (it in recordIds) db.execSQL("UPDATE record SET state = $GONE WHERE record_id = ? AND state = $LIVE", arrayOf<Any>(it))
    }

    /**
     * Of what the source has deleted, only a record whose time another one from the same
     * source covers goes: that is a correction, and both together would count twice.
     */
    fun corrected(recordIds: List<String>) = if (recordIds.isEmpty()) Unit else inTransaction { db ->
        val ids = recordIds.flatMap { db.rows("SELECT id FROM record WHERE record_id = ? AND state = $GONE", it) { getLong(0) } }
        for (id in ids) if (db.overlapping(id, LIVE).isNotEmpty()) db.drop(id)
    }

    /** Deletes sessions for good: their records are remembered, so reading them again does not bring them back. */
    fun delete(source: String, sessions: List<Session>) = inTransaction { db ->
        for (it in sessions) {
            val said = it.type == SessionType.ACTIVITY && db.isMeant(it)
            db.forget(
                db.rows(
                    "SELECT record FROM session JOIN source ON source.id = source WHERE name = ? AND type = ? AND start = ? AND end = ? AND title = ?",
                    source, it.type.id, it.start, it.end, it.title,
                ) { getLong(0) } +
                    // From the copy, the kind of activity came back as a record of its own.
                    if (it.type != SessionType.ACTIVITY) emptyList() else db.rows(
                        "SELECT record.id FROM record JOIN source ON source.id = source WHERE record_id = ? AND name = ?",
                        restoredName(Sheet.typeOf(Metric.SPORT), it.start, it.end), source,
                    ) { getLong(0) },
            )
            // Another app may have recorded the same activity.
            if (said && it.end !in db.endsAt(it.start)) db.choose(it, null)
        }
    }

    /** Deletes one recording of a workout. What the person has [chosen] stays with the [rest], but never in the place of a choice for another activity. */
    fun delete(source: String, recording: Session, rest: List<Session>, chosen: Sport?) = inTransaction { db ->
        delete(source, listOf(recording))
        if (chosen != null && rest.none { db.isMeant(it) }) rest.find { db.saidAt(it.start) == null }?.let { db.choose(it, chosen) }
    }

    /** The same for one measurement of the body. */
    fun delete(measurement: Measurement) = inTransaction { db ->
        db.forget(
            db.rows(
                "SELECT DISTINCT record FROM sample JOIN source ON source.id = source WHERE type IN (${BODY.ids()}) AND start = ? AND name = ?",
                measurement.time, measurement.source,
            ) { getLong(0) },
        )
    }

    /**
     * Takes an import back: as if the app had never been there, nor any of its devices. What the person chose for a
     * workout stays with its other recordings. Without any it waits for the file to come back.
     */
    fun remove(app: String) = inTransaction { db ->
        val chosen = chosen()
        val left = if (chosen.isEmpty()) emptyList() else workouts(0).mapNotNull { recordings ->
            val (own, rest) = recordings.partition { (source) -> appOf(source) == app }
            own.map { it.second }.find { (it.start to it.end) in chosen }?.takeIf { rest.isNotEmpty() }?.let { it to rest.map { (_, session) -> session } }
        }
        for (table in listOf("sample", "session", "record")) db.execSQL("DELETE FROM $table WHERE source IN (SELECT id FROM source WHERE $SAME_APP)", sameApp(app))
        for ((said, rest) in left) {
            db.choose(said, null)
            choose(rest, chosen.getValue(said.start to said.end))
        }
    }

    /** And for one blood pressure reading. */
    fun delete(reading: BloodPressure) = inTransaction { db ->
        db.forget(
            db.rows(
                "SELECT DISTINCT record FROM sample JOIN source ON source.id = source WHERE type IN (${Metric.SYSTOLIC.id}, ${Metric.DIASTOLIC.id}) AND start = ? AND name = ?",
                reading.time, reading.source,
            ) { getLong(0) },
        )
    }

    /** Everything measured of the body on one day, from all sources. */
    fun measurements(day: LocalDate): List<Measurement> = readableDatabase.rows(
        "SELECT name, start, offset_s, type, value FROM sample $FROM_SOURCE WHERE type IN (${BODY.ids()}) AND (start / 1000 + offset_s) / 86400 = ? ORDER BY start",
        day.toEpochDay(),
    ) { Triple(getString(0), getLong(1), getInt(2)) to (Metric.entries.first { it.id == getInt(3) } to getDouble(4)) }
        .groupBy({ it.first }, { it.second }).map { (key, values) -> Measurement(key.first, key.second, key.third, values.toMap()) }

    /** Whose measurements openScale's are. Null before the first reading. */
    fun person(): Person? = people("name = '$OPEN_SCALE'").firstOrNull()

    private fun people(where: String): List<Person> = readableDatabase.rows("SELECT person FROM source WHERE person IS NOT NULL AND $where") { Person.of(getString(0))!! }

    /** The time zone that each measurement of openScale got when it was read first. */
    fun scaleOffsets(): Map<Long, Int> =
        readableDatabase.rows("SELECT start, offset_s FROM sample JOIN source ON source.id = source WHERE name LIKE '$OPEN_SCALE%' AND type IN (${BODY.ids()})") { getLong(0) to getInt(1) }.toMap()

    /**
     * From now on openScale's measurements are those of [person], one of the
     * [people] there. If it was somebody else before, the measurements until now
     * are put aside under another source name, which no screen shows, until that
     * person is chosen again.
     */
    fun setPerson(person: Person, people: List<Person>) = if (person() == person) Unit else inTransaction { db ->
        val before = person()
        // Of those stored, who this can be. The name says more than the number here too.
        val stored = people("true").filter { it.among(people) == person }
        val back = stored.find { it == person } ?: stored.find { it.name == person.name } ?: stored.firstOrNull()
        if (before != null && back != before) {
            db.execSQL("UPDATE source SET name = ? WHERE name = ?", arrayOf(aside(before), OPEN_SCALE))
            if (back != null) db.execSQL("UPDATE source SET name = ? WHERE name = ?", arrayOf(OPEN_SCALE, aside(back)))
        }
        db.execSQL("INSERT OR IGNORE INTO source (name) VALUES (?)", arrayOf(OPEN_SCALE))
        db.execSQL("UPDATE source SET person = ? WHERE name = ?", arrayOf(person.text, OPEN_SCALE))
    }

    private fun aside(person: Person) = "$OPEN_SCALE$ASIDE${person.text}"

    fun progress(path: String): Progress? =
        readableDatabase.rows("SELECT token, read_at, history, error, again FROM progress WHERE path = ?", path) {
            Progress(getText(0), getLong(1), getInt(2) == 1, getText(3), getInt(4) == 1)
        }.firstOrNull()

    /** Whether something could not be read, of some [paths]. */
    fun failed(paths: Collection<String>): Boolean = readableDatabase.rows("SELECT path FROM progress WHERE error IS NOT NULL") { getString(0) }.any { it in paths }

    fun save(path: String, progress: Progress) = writableDatabase.execSQL(
        "INSERT OR REPLACE INTO progress VALUES (?, ?, ?, ?, ?, ?)",
        arrayOf<Any?>(path, progress.token, progress.readAt, if (progress.history) 1 else 0, progress.error, if (progress.again) 1 else 0),
    )

    /** Measured at night: what comes after 18:00 belongs to the next day. */
    private fun shift(metric: Metric) = if (metric in AT_NIGHT) 6 * HOUR / 1000 else 0

    /** One value per day and source: steps added up, HRV averaged, otherwise the last value of the day. Not for the heart rate: see [averageHeartRates]. */
    fun days(metric: Metric, since: Long): List<DayValue> {
        if (metric == Metric.STEPS) return StepSums().apply { eachStep(since, ::add) }.days
        return days(metric, since, names())
    }

    /** Only of some [sources], by their number. */
    private fun days(metric: Metric, since: Long, sources: Map<Long, String>): List<DayValue> {
        val value = when (metric) {
            in AT_NIGHT -> "avg(value)"
            else -> "value"
        }
        val shift = shift(metric)
        return readableDatabase.rows(
            "SELECT (start / 1000 + offset_s + $shift) / 86400 AS day, source, $value, max(start) " +
                "FROM sample WHERE type = ? AND start >= ? AND source IN (${sources.keys.joinToString()}) GROUP BY day, source",
            metric.id, since,
        ) { DayValue(LocalDate.ofEpochDay(getLong(0)), sources.getValue(getLong(1)), getDouble(2)) }
    }

    /**
     * The value of each night, per source, for what may be measured all day but only tells something asleep; see [nightly].
     * How often a source measures tell [all] nights, or a value would change once older ones are read.
     */
    fun asleep(metric: Metric, nights: Collection<Night>, since: Long = 0, all: Collection<Night> = nights): List<DayValue> {
        val asleep = during(metric, nights) { it.sleep }
        val from = nights.minOfOrNull { it.start } ?: Long.MAX_VALUE
        val until = nights.maxOfOrNull { it.end + 1 } ?: from
        val others = mutableSetOf<String>()
        eachDay(metric, if (metric in AT_NIGHT) minOf(from, since) else from, if (metric in AT_NIGHT) Long.MAX_VALUE else until) { _, sources -> others += sources.keys }
        // Mostly the readings while asleep already tell, and the rest need not be read.
        others -= often(asleep)
        if (others.isEmpty()) return asleep.map { it.first }
        // A value for the whole night may stand at its very end.
        val whole = if (metric in AT_NIGHT) days(metric, since, names().filterValues { it in others }) else during(metric, nights, others) { night -> night.sessions.map { it.start to it.end + 1 } }.map { it.first }
        return nightly(asleep.map { it.first }, asleep + during(metric, all, others) { listOf(it.start to it.end + 1) }, whole)
    }

    /** The same from what is stored, [of] some sources or all. Some nights at a time: a device can measure every few seconds for years. */
    private fun during(metric: Metric, nights: Collection<Night>, of: Set<String>? = null, stretches: (Night) -> List<Pair<Long, Long>>): List<Pair<DayValue, Int>> {
        val some = nights.filter { stretches(it).isNotEmpty() }
        // Averages are added up in this order, and another one can round differently.
        val place = some.withIndex().associate { (i, it) -> it.day to i / 100 }
        val number = names().values.withIndex().associate { (i, it) -> it to i }
        return some.groupBy { it.start / (20 * DAY) }.values.flatMap { its -> during(readings(metric, its.minOf { it.start }, its.maxOf { it.end } + 1, of), its, stretches) }
            .sortedWith(compareBy({ (it, _) -> place[it.day] }, { (it, _) -> it.day }, { (it, _) -> number[it.source] }))
    }

    /** Newest first. Only whole readings: one half says nothing. */
    fun bloodPressure(since: Long): List<BloodPressure> = readableDatabase.rows(
        "SELECT name, upper.start, upper.offset_s, upper.value, lower.value FROM sample AS upper JOIN sample AS lower " +
            "ON lower.type = ? AND lower.start = upper.start AND lower.source = upper.source " +
            "JOIN source ON source.id = upper.source WHERE upper.type = ? AND upper.start >= ? ORDER BY upper.start DESC",
        Metric.DIASTOLIC.id, Metric.SYSTOLIC.id, since,
    ) { BloodPressure(getString(0), getLong(1), getInt(2), getDouble(3), getDouble(4)) }

    /**
     * A workout as its [recordings] have it. The first one leads, and the others only add what
     * that did not measure. Last come devices of the same apps, unless they have a recording of
     * their own during that time. No other app: it may have counted something else.
     */
    fun workout(recordings: List<Pair<String, Session>>, chosen: Sport? = null): Combined {
        val all = recordings.map { (source, session) -> measured(source, session, chosen) }
        val recorders = recorders(recordings.minOf { it.second.start }, recordings.maxOf { it.second.end })
        val rest = all.flatMap { it.drop(1) }.filter { it.source !in recorders }
        return Combined(all.first().first(), all.drop(1).map { it.first() } + rest)
    }

    /** The sources with an activity of their own during a time. What they measured belongs to that. */
    fun recorders(from: Long, to: Long): Set<String> = readableDatabase.rows(
        "SELECT DISTINCT name FROM session $FROM_SOURCE WHERE type = ? AND start < ? AND end > ?", SessionType.ACTIVITY.id, to, from,
    ) { getString(0) }.toSet()

    /** What a [source] measured during a session, then what other devices of the same app did. */
    private fun measured(source: String, session: Session, chosen: Sport? = null): List<Workout> {
        val all = readableDatabase.rows(
            "SELECT name, type, start, end, offset_s, value FROM sample $FROM_SOURCE " +
                "WHERE type IN (${IN_WORKOUTS.ids()}) AND start >= ? AND start < ? AND end <= ? AND $SAME_APP ORDER BY start",
            session.start, session.end, session.end, *sameApp(source),
        ) { getString(0) to Metric.entries.first { it.id == getInt(1) }.let { Sample(it, getLong(2), getLong(3), getInt(4), getDouble(5)) } }
            .groupBy({ it.first }, { it.second })
        fun workout(name: String) = Workout(name, session, all[name].orEmpty().groupBy { it.metric }, chosen)
        return (listOf(source) + (all.keys - source).sorted()).map(::workout)
    }

    /** Workouts since a time, each with its recordings; see [workouts]. */
    fun workouts(since: Long): List<List<Pair<String, Session>>> = sessions(SessionType.ACTIVITY, since).let { all ->
        val details by lazy { details(all) }
        workouts(all) { source, it -> details[source to it] ?: 0 }
    }

    /** How many details the source of each session measured during it, without reading them. */
    private fun details(sessions: List<Pair<String, Session>>): Map<Pair<String, Session>, Int> {
        val ids = names().entries.associate { (id, name) -> name to id }
        val found = mutableMapOf<Pair<String, Session>, MutableSet<Detail>>()
        for (some in sessions.chunked(500)) readableDatabase.each(
            "WITH session (place, source, first, last) AS (VALUES ${some.withIndex().joinToString { (i, it) -> "($i, ${ids.getValue(it.first)}, ${it.second.start}, ${it.second.end})" }}), " +
                "kind (type) AS (VALUES ${Detail.entries.flatMap { it.metrics }.joinToString { "(${it.id})" }}) SELECT place, type FROM session CROSS JOIN kind " +
                "WHERE EXISTS (SELECT 1 FROM sample WHERE sample.type = kind.type AND start >= first AND start < last AND end <= last AND sample.source = session.source)",
        ) { found.getOrPut(some[getInt(0)], ::mutableSetOf) += Detail.of(Metric.entries.first { it.id == getInt(1) }) }
        return found.mapValues { it.value.size }
    }

    /** Every record of steps since a time, with its source, in the order in which they begin. */
    fun steps(since: Long): List<Pair<String, Sample>> = buildList { eachStep(since) { source, it -> add(source to it) } }

    private fun eachStep(since: Long, use: (String, Sample) -> Unit) = atOnce {
        val number = names().values.withIndex().associate { (i, it) -> it to i }
        // Days share some time if somebody was in another time zone: what begins before the next one can begin is complete.
        val open = mutableListOf<Pair<String, Sample>>()
        fun done(before: Long) {
            val (ready, rest) = open.partition { it.second.start < before }
            for ((source, it) in ready.sortedWith(compareBy({ it.second.start }, { number[it.first] }))) use(source, it)
            open.clear()
            open += rest
        }
        eachDay(Metric.STEPS, since) { day, sources ->
            done(begin(day.toEpochDay()))
            for ((source, its) in sources) its.readings.mapTo(open) { source to it }
        }
        done(Long.MAX_VALUE)
    }

    /** The minute of each day at which a source began to measure the heart rate. A device does so even while nobody walks. */
    fun begins(since: Long): Map<Pair<LocalDate, String>, Int> = buildMap {
        eachHeartRateDay(since) { day, sources -> for ((source, readings) in sources) put(day to source, readings.minOf { Math.floorMod(it.start / 1000 + it.offset, 86_400L) }.toInt() / 60) }
    }

    /** Up to when a source has delivered steps or heart rate since a time. A device measures its heart rate even while nobody walks. */
    fun until(source: String, since: Long): Long? = readableDatabase.rows(
        "SELECT max(end) FROM sample JOIN source ON source.id = source WHERE type IN (${Metric.STEPS.id}, ${Metric.HEART_RATE.id}) AND start >= ? AND end > ? AND name = ?",
        // What began before that time can reach into it.
        since - 24 * HOUR, since, source,
    ) { if (isNull(0)) null else getLong(0) }.single()

    /** The average heart rate in each stretch of so many [minutes] of a day. */
    fun heartRateByTime(since: Long, minutes: Int): List<SlotValue> =
        buildList { eachHeartRateDay(since) { day, sources -> for ((source, readings) in sources) addAll(heartRateByTime(day, source, readings, minutes)) } }

    /** Heart rate in a stretch of time, from the best source. */
    fun heartRate(from: Long, to: Long, by: Comparator<String>): List<Sample> = heartRates(from, to).let { all -> all[all.keys.minWithOrNull(by)] }.orEmpty()

    /** The same from each source. */
    fun heartRates(from: Long, to: Long): Map<String, List<Sample>> = readings(Metric.HEART_RATE, from, to)

    /** All of a metric in [PACKABLE] during a time per source, in the order in which they begin. [of]: only of these sources. */
    private fun readings(metric: Metric, from: Long, to: Long = Long.MAX_VALUE, of: Set<String>? = null): Map<String, List<Sample>> {
        val all = mutableMapOf<String, MutableList<Sample>>()
        eachDay(metric, from, to) { _, sources -> for ((source, its) in sources) if (of == null || source in of) all.getOrPut(source, ::mutableListOf) += its.readings }
        // Days can share some time if somebody was in another time zone.
        for (its in all.values) its.sortBy { it.start }
        return all
    }

    /** The average heart rate per day and source; see [heartRateOfDay]. */
    fun averageHeartRates(since: Long, today: LocalDate): List<DayValue> = buildList {
        eachDay(Metric.HEART_RATE, since) { day, sources ->
            for ((source, its) in sources) (if (its.average != null && day < today) its.average.value else heartRateOfDay(day, its.readings, today))?.let { add(DayValue(day, source, it)) }
        }
    }

    /** The readings of each day per source, one day after the other: years of them do not fit into memory. */
    fun eachHeartRateDay(since: Long, use: (LocalDate, Map<String, List<Sample>>) -> Unit) = eachDay(Metric.HEART_RATE, since) { day, sources -> use(day, sources.mapValues { it.value.readings }) }

    /** What a source measured on a day, at least one reading. [average]: known already, which can also be that there is none. */
    private class OfDay(readings: Lazy<List<Sample>>, val average: Average? = null) {
        val readings by readings

        class Average(val value: Double?)
    }

    /** All of a metric in [PACKABLE] from a time on, and before another. Days that are over are packed, the others are read one by one; see [pack]. */
    private fun eachDay(metric: Metric, since: Long, to: Long = Long.MAX_VALUE, use: (LocalDate, Map<String, OfDay>) -> Unit) = atOnce {
        val names = names()
        val until = packedUntil(metric)
        var day = 0L
        // With the time of their first reading, which gives the order.
        val sources = mutableListOf<Triple<Long, String, OfDay>>()
        fun done() {
            if (sources.isNotEmpty()) use(LocalDate.ofEpochDay(day), sources.sortedBy { it.first }.associate { it.second to it.third })
            sources.clear()
        }
        readableDatabase.each(
            "SELECT day, source, first, last, average, readings FROM packed WHERE type = ? AND day >= ? AND day <= ? ORDER BY day", metric.id, earliest(since), latest(to),
        ) {
            val name = names[getLong(1)]
            if (name == null || getLong(3) < since || getLong(2) >= to) return@each
            if (getLong(0) != day) done()
            day = getLong(0)
            val bytes = getBlob(5)
            if (getLong(2) >= since && getLong(3) < to) {
                sources += Triple(getLong(2), name, OfDay(lazy { unpacked(metric, bytes) }, OfDay.Average(if (isNull(4)) null else getDouble(4))))
            } else {
                // Of a part of the day there can be none at all, although it has some before and after.
                val part = unpacked(metric, bytes).filter { it.start in since until to }
                if (part.isNotEmpty()) sources += Triple(part.first().start, name, OfDay(lazyOf(part)))
            }
        }
        done()
        readableDatabase.eachUnpacked(metric, maxOf(since, begin(until)), to) { on, all ->
            if (on.toEpochDay() >= until) all.mapNotNull { (id, readings) -> names[id]?.let { it to OfDay(lazyOf(readings)) } }.toMap().takeIf { it.isNotEmpty() }?.let { use(on, it) }
        }
    }

    /** The same from the single values, per number of the source. */
    private fun SQLiteDatabase.eachUnpacked(metric: Metric, since: Long, to: Long, use: (LocalDate, Map<Long, List<Sample>>) -> Unit) {
        val open = sortedMapOf<LocalDate, MutableMap<Long, MutableList<Sample>>>()
        each("SELECT source, start, end, offset_s, value FROM sample WHERE type = ? AND start >= ? AND start < ? ORDER BY start", metric.id, since, to) {
            val reading = Sample(metric, getLong(1), getLong(2), getInt(3), getDouble(4))
            // A day is over once it is over in every time zone: a source can have been in another one.
            while (open.isNotEmpty() && reading.start >= (open.firstKey().toEpochDay() + 1) * DAY + ZONES * HOUR) open.pollFirstEntry()!!.let { (day, sources) -> use(day, sources) }
            open.getOrPut(dayOf(reading.start, reading.offset), ::mutableMapOf).getOrPut(getLong(0), ::mutableListOf) += reading
        }
        open.forEach(use)
    }

    /** The first day whose values are not packed yet, far in the past if none are. */
    private fun packedUntil(metric: Metric): Long = readableDatabase.rows("SELECT day FROM packed_until WHERE type = ?", metric.id) { getLong(0) }.firstOrNull() ?: NEVER

    /** Whether all but the last weeks before [today] is packed, so that years are read in a moment. */
    fun packed(today: LocalDate) = PACKABLE.all { packedUntil(it) > today.toEpochDay() - 30 }

    /**
     * Packs the days before [today], which hardly change any more: a day in one row is read much faster than a thousand
     * values. They stay as they are as well. A few weeks at a time, so that nothing else has to wait long.
     */
    fun pack(today: LocalDate) {
        for (metric in PACKABLE) {
            do { val more = inTransaction(counts = false) { it.pack(metric, today.toEpochDay()) } } while (more)
        }
    }

    /** Whether there is more. */
    private fun SQLiteDatabase.pack(metric: Metric, today: Long): Boolean {
        val until = packedUntil(metric)
        if (until >= today) return false
        val next = rows("SELECT start FROM sample WHERE type = ? AND start >= ? ORDER BY start LIMIT 1", metric.id, begin(until)) { getLong(0) }.firstOrNull() ?: Long.MAX_VALUE
        // Nothing to pack in between.
        val from = maxOf(until, earliest(next)).coerceAtMost(today)
        val end = minOf(from + 20, today)
        eachUnpacked(metric, begin(from), latestEnd(end)) { day, sources ->
            if (day.toEpochDay() in from until end) for ((source, readings) in sources) execSQL(
                "INSERT INTO packed (type, day, source, first, last, newest, count, average, readings) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                // The day after stands for any on which it is over.
                arrayOf<Any?>(
                    metric.id, day.toEpochDay(), source, readings.first().start, readings.last().start, readings.maxOf { it.end }, readings.size,
                    if (metric == Metric.HEART_RATE) heartRateOfDay(day, readings, day.plusDays(1)) else null, readings.packed(),
                ),
            )
        }
        execSQL("INSERT OR REPLACE INTO packed_until VALUES (?, ?)", arrayOf<Any>(metric.id, end))
        return end < today
    }

    /** All sources that are shown, by their number. */
    private fun names(): Map<Long, String> = readableDatabase.rows("SELECT id, name FROM source WHERE $SHOWN ORDER BY id") { getLong(0) to getString(1) }.toMap()

    /** Which source counts for each type: the one with values on the most days since a time. */
    fun order(since: Long): Order {
        val today = LocalDate.now()
        fun days(metric: Metric) = mutableMapOf<String, Int>().apply { eachDay(metric, since) { day, sources -> if (day <= today) for (source in sources.keys) merge(source, 1, Int::plus) } }
        fun days(table: String, type: Int, time: String, shift: Long = 0) = readableDatabase.rows(
            // Not the coming night, which begins at 18:00.
            "SELECT name, count(DISTINCT ($time / 1000 + offset_s + $shift) / 86400) FROM $table $FROM_SOURCE " +
                "WHERE type = ? AND $time >= ? AND ($time / 1000 + offset_s + $shift) / 86400 <= ? GROUP BY source",
            type, since - shift * 1000, today.toEpochDay(),
        ) { getString(0) to getInt(1) }.toMap()
        val nights = sessions(SessionType.SLEEP, since).groupBy { it.first }.mapValues { (_, own) -> Night.of(own).size }
        // First also on days before that time, even if it has nothing newer.
        val scales = readableDatabase.rows("SELECT name FROM source WHERE name LIKE '$OPEN_SCALE%' AND $SHOWN") { getString(0) to 0 }.toMap()
        return Order.automatic(
            Order.METRICS.associate { Sheet.typeOf(it) to (if (it in BODY) scales else emptyMap()) + if (it in PACKABLE && it !in AT_NIGHT) days(it) else days("sample", it.id, "start", shift(it)) } +
                Order.SESSIONS.associate { Sheet.typeOf(it) to if (it == SessionType.SLEEP) nights else days("session", it.id, "start") },
        )
    }

    /** Newest first, with their sources. */
    fun sessions(type: SessionType, since: Long, limit: Int = -1): List<Pair<String, Session>> = readableDatabase.rows(
        "SELECT name, start, end, offset_s, title, stages, ifnull(start_offset_s, offset_s) FROM session $FROM_SOURCE WHERE type = ? AND end >= ? ORDER BY end DESC LIMIT $limit",
        type.id, since,
    ) { getString(0) to Session(type, getLong(1), getLong(2), getInt(3), getString(4), decodeStages(getString(5), getLong(1)), getInt(6)) }

    /** The app or any of its devices. */
    fun has(app: String): Boolean = readableDatabase.rows("SELECT 1 FROM record JOIN source ON source.id = source WHERE $SAME_APP LIMIT 1", *sameApp(app)) { true }.isNotEmpty()

    /** From when to when some sources have values. Null without any. */
    fun span(from: (String) -> Boolean): Pair<Long, Long>? = begins(from).let { all ->
        val ids = ids(from)
        val ends = Metric.entries.mapNotNull { newest("sample", it.id, ids) } + SessionType.entries.mapNotNull { newest("session", it.id, ids) }
        ends.maxOrNull()?.let { end -> all.minOfOrNull { it.second }?.to(end) }
    }

    /** Since when some sources have values of each type, the oldest first. Without the details of activities. */
    fun since(from: (String) -> Boolean): List<Pair<String, Long>> = begins(from).filter { (type) -> type !in IN_WORKOUTS.map { it.title } }.sortedBy { it.second }

    private fun begins(from: (String) -> Boolean): List<Pair<String, Long>> = ids(from).let { ids ->
        Metric.entries.mapNotNull { metric -> oldest("sample", metric.id, ids)?.let { metric.title to it } } +
            SessionType.entries.mapNotNull { type -> oldest("session", type.id, ids)?.let { type.title to it } }
    }

    private fun ids(from: (String) -> Boolean): String =
        names().filterValues(from).keys.joinToString()

    // The index is in the order of time, so both look only at the beginning or the end of years of values.
    private fun oldest(table: String, type: Int, ids: String): Long? =
        readableDatabase.rows("SELECT start FROM $table WHERE type = ? AND source IN ($ids) ORDER BY start LIMIT 1", type) { getLong(0) }.firstOrNull()

    private fun newest(table: String, type: Int, ids: String): Long? =
        readableDatabase.rows("SELECT end FROM $table WHERE type = ? AND source IN ($ids) ORDER BY start DESC LIMIT 1", type) { getLong(0) }.firstOrNull()

    fun has(metric: Metric): Boolean = oldest("sample", metric.id, ids { true }) != null

    /** All that have values of a type. */
    fun sources(metric: Metric): List<String> = sources("sample", metric.id)

    fun sources(type: SessionType): List<String> = sources("session", type.id)

    private fun sources(table: String, type: Int) = readableDatabase.rows("SELECT name FROM source WHERE $SHOWN AND id IN (SELECT DISTINCT source FROM $table WHERE type = ?)", type) { getString(0) }

    fun delivered(metric: Metric): List<Delivered> = if (metric !in PACKABLE) delivered("sample", metric.id) else atOnce {
        val names = names()
        val until = packedUntil(metric)
        fun of(sql: String, vararg values: Any) = readableDatabase.rows(sql, metric.id, *values) { names[getLong(0)]?.let { Delivered(it, getInt(1), getLong(2)) } }.filterNotNull()
        val packed = of("SELECT source, sum(count), max(newest) FROM packed WHERE type = ? GROUP BY source")
        val others = of("SELECT source, count(*), max(end) FROM sample WHERE type = ? AND start >= ? AND start / 1000 + offset_s >= ? GROUP BY source", begin(until), until * 86_400)
        (packed + others).groupBy { it.source }.map { (source, all) -> Delivered(source, all.sumOf { it.count }, all.maxOf { it.newest }) }.sortedByDescending { it.newest }
    }

    fun delivered(type: SessionType): List<Delivered> = delivered("session", type.id)

    private fun delivered(table: String, type: Int) = readableDatabase.rows(
        "SELECT name, count(*), max(end) FROM $table $FROM_SOURCE WHERE type = ? GROUP BY source ORDER BY 3 DESC", type,
    ) { Delivered(getString(0), getInt(1), getLong(2)) }

    /** Everything has to be sent, because the copy starts from nothing or may have missed something, also that values were deleted. */
    fun sendAll() = inTransaction(counts = false) { db ->
        db.execSQL("INSERT OR REPLACE INTO waiting (kind, type, source, day) SELECT kind, type, source, day FROM sent")
        db.execSQL("DELETE FROM sent")
        for ((table, kind) in TABLES) db.execSQL("INSERT OR REPLACE INTO waiting (kind, type, source, day) SELECT DISTINCT $kind, type, name, start / $DAY FROM $table $FROM_SOURCE")
    }

    /**
     * Sheets that differ from what was sent, the newest days first, until their
     * text is about [length] characters long. What only looked changed, because
     * the same values were stored again, leaves the list here.
     */
    fun waiting(length: Int): List<Waiting> {
        val found = mutableListOf<Waiting>()
        var size = 0
        var after = Long.MAX_VALUE to Long.MAX_VALUE
        while (size < length) {
            val rows = readableDatabase.rows(
                "SELECT mark, kind, type, day, source FROM waiting WHERE day < ? OR (day = ? AND mark < ?) ORDER BY day DESC, mark DESC LIMIT 50",
                after.first, after.first, after.second,
            ) { (0..3).map(::getLong) to getString(4) }
            if (rows.isEmpty()) break
            for ((numbers, source) in rows) {
                if (size >= length) break
                val (mark, kind, type, day) = numbers
                after = day to mark
                val waiting = Waiting(sheet(kind, type, source, day), mark, kind, type)
                val text = waiting.sheet.json()
                if (hashSent(waiting) == hash(text)) done(waiting) else {
                    found += waiting
                    size += text.length
                }
            }
        }
        return found
    }

    /** What the mailbox has taken. A sheet that changed meanwhile stays on the list. */
    fun sent(sheets: List<Waiting>) = inTransaction(counts = false) { db ->
        for (it in sheets) {
            db.execSQL("INSERT OR REPLACE INTO sent VALUES (?, ?, ?, ?, ?)", arrayOf<Any>(it.kind, it.type, it.sheet.source, it.sheet.day, hash(it.sheet.json())))
            done(it)
        }
    }

    /** Whether something may still have to be sent. */
    fun unsent(): Boolean = readableDatabase.rows("SELECT 1 FROM waiting LIMIT 1") { true }.any()

    private fun done(it: Waiting) = writableDatabase.execSQL("DELETE FROM waiting WHERE mark = ?", arrayOf<Any>(it.mark))

    private fun hashSent(it: Waiting): String? = readableDatabase.rows(
        "SELECT hash FROM sent WHERE kind = ? AND type = ? AND source = ? AND day = ?", it.kind, it.type, it.sheet.source, it.sheet.day,
    ) { getString(0) }.firstOrNull()

    private fun hash(text: String): String = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun sheet(kind: Long, type: Long, source: String, day: Long): Sheet {
        val where = "WHERE type = ? AND start >= ? AND start < ? AND source = (SELECT id FROM source WHERE name = ?) ORDER BY start"
        val values = arrayOf<Any>(type, day * DAY, (day + 1) * DAY, source)
        return if (kind == 0L) Sheet(Sheet.typeOf(Metric.entries.first { it.id.toLong() == type }), source, day, readableDatabase.rows("SELECT start, end, offset_s, value FROM sample $where", *values) {
            Sheet.Number(getLong(0), getLong(1), getInt(2), getDouble(3))
        }) else Sheet(Sheet.typeOf(SessionType.entries.first { it.id.toLong() == type }), source, day, readableDatabase.rows("SELECT start, end, offset_s, title, stages, start_offset_s FROM session $where", *values) {
            Sheet.Stretch(getLong(0), getLong(1), getInt(2), getString(3), getString(4), if (isNull(5)) null else getInt(5))
        })
    }

    private fun SQLiteDatabase.clear(record: Long) {
        execSQL("DELETE FROM sample WHERE record = ?", arrayOf<Any>(record))
        execSQL("DELETE FROM session WHERE record = ?", arrayOf<Any>(record))
    }

    private fun SQLiteDatabase.drop(record: Long) {
        clear(record)
        execSQL("DELETE FROM record WHERE id = ?", arrayOf<Any>(record))
    }

    private fun SQLiteDatabase.forget(records: List<Long>) = records.forEach {
        clear(it)
        execSQL("UPDATE record SET state = $DELETED WHERE id = ?", arrayOf<Any>(it))
    }

    /**
     * Other records in this [state] from the same source and of the same type
     * that share some time with [record]. Only for sessions and [STRETCHES]: other
     * values have one moment, and the same moment is stored once anyway.
     */
    private fun SQLiteDatabase.overlapping(record: Long, state: Int): List<Long> = listOf(
        "session" to "",
        // Without the lower limit, each record would be compared with all older ones. A calendar day can have 25 hours.
        "sample" to "AND mine.type IN (${STRETCHES.ids()}) AND other.start > mine.start - ${48 * HOUR}",
    ).flatMap { (table, limit) ->
        rows(
            "SELECT DISTINCT other.record FROM $table mine JOIN $table other ON other.type = mine.type AND other.source = mine.source " +
                "AND other.start < mine.end AND other.end > mine.start AND other.record != mine.record $limit " +
                "JOIN record ON record.id = other.record WHERE mine.record = ? AND state = ? " +
                // See [replaceRestored].
                "AND (record_id NOT LIKE '$RESTORED %' OR ${if (table == "session") "mine.type = ${SessionType.ACTIVITY.id}" else "0"})",
            record, state,
        ) { getLong(0) }
    }

    private fun SQLiteDatabase.idOf(find: String, insert: String, vararg values: Any): Long =
        rows(find, *values) { getLong(0) }.firstOrNull() ?: run {
            execSQL(insert, values)
            rows("SELECT last_insert_rowid()") { getLong(0) }.single()
        }

    private fun <T> SQLiteDatabase.rows(sql: String, vararg values: Any, row: Row.() -> T): List<T> = buildList { each(sql, *values) { add(row()) } }

    /** The columns of a row. */
    private class Row(private val query: SQLiteRawStatement) {
        fun getLong(column: Int) = query.getColumnLong(column)
        fun getInt(column: Int) = query.getColumnInt(column)
        fun getDouble(column: Int) = query.getColumnDouble(column)
        fun getText(column: Int): String? = query.getColumnText(column)
        fun getString(column: Int): String = getText(column)!!
        fun getBlob(column: Int): ByteArray = query.getColumnBlob(column)!!
        fun isNull(column: Int) = query.getColumnType(column) == SQLiteRawStatement.SQLITE_DATA_TYPE_NULL
    }

    /** Row by row, without the copies and the looking back of a cursor: that is several times as fast. It needs a transaction. */
    private fun SQLiteDatabase.each(sql: String, vararg values: Any, row: Row.() -> Unit) {
        fun read() = createRawStatement(sql).use { query ->
            values.forEachIndexed { i, it -> if (it is Number) query.bindLong(i + 1, it.toLong()) else query.bindText(i + 1, it.toString()) }
            val its = Row(query)
            while (query.step()) its.row()
        }
        if (inTransaction()) read() else atOnce(::read)
    }

    /** All that is read meanwhile is from the same moment, whatever is stored at the same time. */
    fun <T> atOnce(read: () -> T): T = readableDatabase.atOnce(read)

    private fun <T> SQLiteDatabase.atOnce(read: () -> T): T {
        if (inTransaction()) return read()
        beginTransactionReadOnly()
        try {
            return read().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    /** Everything that is stored meanwhile counts as a whole or not at all. */
    fun together(work: () -> Unit) = inTransaction { work() }

    /** [counts]: whether it may change what the screens show. */
    private fun <T> inTransaction(counts: Boolean = true, work: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        val whole = !db.inTransaction()
        db.beginTransaction()
        var counted = false
        try {
            return work(db).also {
                if (counts) changed = true
                counted = whole && changed
                db.setTransactionSuccessful()
            }
        } finally {
            if (whole) changed = false
            db.endTransaction()
            // Only now others see it.
            if (counted) versions.incrementAndGet()
        }
    }

    private companion object {
        // What became of a record.
        const val LIVE = 0

        /** Deleted by its source, kept here. */
        const val GONE = 1

        /** Deleted in this app. Holds no values any more. */
        const val DELETED = 2

        /** Between openScale's name and a person put aside. No package name contains it. */
        const val ASIDE = "#"
        const val SHOWN = "name NOT LIKE '%$ASIDE%'"
        const val FROM_SOURCE = "JOIN source ON source.id = source AND $SHOWN"

        /** The app itself or one of its devices; needs [sameApp]. */
        const val SAME_APP = "(name = ? OR substr(name, 1, ?) = ?)"
        fun sameApp(source: String): Array<Any> = appOf(source).let { arrayOf(it, it.length + 1, "$it/") }
        val BODY = Group.BODY.measures.mapNotNull { it.metric }
        val JOURNAL = Question.entries.map { it.metric } + Journal.MORNING
        val AT_NIGHT = setOf(Metric.HRV, Metric.HRV_SDNN)

        /** Measured over a stretch of time, not at one moment. */
        val STRETCHES = listOf(Metric.STEPS, Metric.DISTANCE, Metric.ELEVATION_GAINED, Metric.ACTIVE_CALORIES, Metric.TOTAL_CALORIES)
        val IN_WORKOUTS = listOf(
            Metric.SPORT, Metric.DISTANCE, Metric.SPEED, Metric.POWER, Metric.CYCLING_CADENCE, Metric.STEP_CADENCE,
            Metric.ELEVATION_GAINED, Metric.ACTIVE_CALORIES, Metric.TOTAL_CALORIES,
        )

        fun List<Metric>.ids() = joinToString { "${it.id}" }

        /** What the person can delete one by one, and what can overlap. */
        val DELETABLE = BODY + listOf(Metric.SYSTOLIC, Metric.DIASTOLIC)
        val SINGLE = STRETCHES + DELETABLE + Metric.SPORT

        /** Begins the names of records from the copy, which does not know their real ones. */
        const val RESTORED = "restored"
        fun restoredName(type: String, start: Long, end: Long) = "$RESTORED $type $start $end"

        /** What the person typed has one record per type and day. */
        fun typedName(metric: Metric, day: LocalDate) = "${metric.id} ${day.toEpochDay()}"
        fun sportName(start: Long) = "${Metric.SPORT.id} at $start"

        const val DAY = 24 * HOUR

        /** A record with more samples is not compared with what is stored. */
        const val FEW = 10

        /** What has so many values that a day of them is packed into one row. */
        val PACKABLE = listOf(Metric.STEPS, Metric.HEART_RATE, Metric.HRV, Metric.HRV_SDNN, Metric.RESPIRATORY_RATE, Metric.OXYGEN_SATURATION, Metric.SKIN_TEMPERATURE)

        // Before everything, as a day.
        const val NEVER = -100_000_000L

        /** A time zone can be so many hours behind or ahead. */
        const val ZONES = 18

        /** The first day on which it can be this time anywhere, and the last one. */
        fun earliest(time: Long) = Math.floorDiv(time - ZONES * HOUR, DAY)
        fun latest(time: Long) = if (time == Long.MAX_VALUE) time else Math.floorDiv(time + ZONES * HOUR, DAY)

        /** When a day begins where it begins first, and when it ends where it ends last. */
        fun begin(day: Long) = day * DAY - ZONES * HOUR
        fun latestEnd(day: Long) = day * DAY + ZONES * HOUR
        val TABLES = listOf("sample" to 0, "session" to 1)

        /** Days that are over, packed by [pack]: only to read them fast. All of it can be worked out again from sample. */
        const val PACKED = """
            CREATE TABLE packed (
              type INTEGER NOT NULL, day INTEGER NOT NULL, source INTEGER NOT NULL, first INTEGER NOT NULL, last INTEGER NOT NULL,
              newest INTEGER NOT NULL, count INTEGER NOT NULL, average REAL, readings BLOB NOT NULL,
              PRIMARY KEY (type, day, source)
            );
            CREATE TABLE packed_until (type INTEGER PRIMARY KEY, day INTEGER NOT NULL)
        """

        /** For the encrypted copy: days that changed, and a hash of what was sent. docs/sync.md. */
        const val OUTGOING = """
            CREATE TABLE waiting (
              mark INTEGER PRIMARY KEY AUTOINCREMENT, kind INTEGER NOT NULL, type INTEGER NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL,
              UNIQUE (kind, type, source, day)
            );
            CREATE TABLE sent (
              kind INTEGER NOT NULL, type INTEGER NOT NULL, source TEXT NOT NULL, day INTEGER NOT NULL, hash TEXT NOT NULL,
              PRIMARY KEY (kind, type, source, day)
            ) WITHOUT ROWID
        """

        const val SCHEMA = """
            CREATE TABLE source (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE, person TEXT);
            CREATE TABLE record (
              id INTEGER PRIMARY KEY, record_id TEXT NOT NULL, source INTEGER NOT NULL, state INTEGER NOT NULL DEFAULT 0, version INTEGER NOT NULL DEFAULT 0,
              UNIQUE (record_id, source)
            );
            CREATE TABLE sample (
              type INTEGER NOT NULL, start INTEGER NOT NULL, source INTEGER NOT NULL, end INTEGER NOT NULL,
              offset_s INTEGER NOT NULL, value REAL NOT NULL, record INTEGER NOT NULL,
              PRIMARY KEY (type, start, source)
            ) WITHOUT ROWID;
            CREATE INDEX sample_record ON sample (record);
            CREATE TABLE session (
              record INTEGER PRIMARY KEY, type INTEGER NOT NULL, source INTEGER NOT NULL, start INTEGER NOT NULL,
              end INTEGER NOT NULL, offset_s INTEGER NOT NULL, title TEXT NOT NULL, stages TEXT NOT NULL,
              start_offset_s INTEGER
            );
            CREATE INDEX session_time ON session (type, end);
            CREATE TABLE progress (
              path TEXT PRIMARY KEY, token TEXT, read_at INTEGER NOT NULL, history INTEGER NOT NULL, error TEXT, again INTEGER NOT NULL DEFAULT 0
            ) WITHOUT ROWID
        """
    }
}
