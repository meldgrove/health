package io.github.meldgrove.health

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.decodeStages
import io.github.meldgrove.health.core.encode
import io.github.meldgrove.health.core.rank
import java.time.LocalDate

/** Where reading one type continues. [history]: whether data older than 30 days was allowed. */
data class Progress(val token: String?, val readAt: Long, val history: Boolean, val error: String?)

/** What one source has delivered of one type. */
data class Delivered(val source: String, val count: Int, val newest: Long)

/** What one source measured on the scale at one time. */
data class Measurement(val source: String, val time: Long, val offset: Int, val values: Map<Metric, Double>)

/** A person in openScale. */
data class Person(val id: Long, val name: String) {
    /** Who this is in openScale now. After a reset the numbers start again, so the name says more. */
    fun among(people: List<Person>): Person? = people.find { it == this } ?: people.find { it.name == name } ?: people.find { it.id == id }
}

/** The database. How and why: docs/storage.md. A null [name] keeps it in memory, for tests. */
class Store(context: Context, name: String? = "health.db") : SQLiteOpenHelper(context, name, null, 2) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) = SCHEMA.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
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

    /**
     * Stores records, replacing earlier versions of the same ones. What was
     * deleted in this app stays away.
     */
    fun put(records: List<Record>) = inTransaction { db ->
        for (record in records) {
            val source = db.idOf("SELECT id FROM source WHERE name = ?", "INSERT INTO source (name) VALUES (?)", record.source)
            val id = db.idOf(
                "SELECT id FROM record WHERE record_id = ? AND source = ?", "INSERT INTO record (record_id, source) VALUES (?, ?)",
                record.recordId, source,
            )
            if (db.rows("SELECT state FROM record WHERE id = ?", id) { getInt(0) }.single() == DELETED) continue
            db.execSQL("UPDATE record SET state = $LIVE WHERE id = ? AND state != $LIVE", arrayOf<Any>(id))
            db.clear(id)
            for (it in record.samples) db.execSQL(
                "INSERT OR REPLACE INTO sample VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(it.metric.id, it.start, source, it.end, it.offset, it.value, id),
            )
            for (it in record.sessions) db.execSQL(
                "INSERT OR REPLACE INTO session VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(id, it.type.id, source, it.start, it.end, it.offset, it.title, it.stages.encode(it.start)),
            )
            for (it in db.overlapping(id, GONE)) db.drop(it)
        }
    }

    /**
     * Keeps what the source has deleted. Only a record whose time another one
     * from the same source covers goes: that is a correction, and both together
     * would count twice.
     */
    fun gone(recordIds: List<String>) = inTransaction { db ->
        val ids = recordIds.flatMap { db.rows("SELECT id FROM record WHERE record_id = ? AND state = $LIVE", it) { getLong(0) } }
        for (id in ids) db.execSQL("UPDATE record SET state = $GONE WHERE id = ?", arrayOf<Any>(id))
        for (id in ids) if (db.overlapping(id, LIVE).isNotEmpty()) db.drop(id)
    }

    /** Deletes sessions for good: their records are remembered, so reading them again does not bring them back. */
    fun delete(source: String, sessions: List<Session>) = inTransaction { db ->
        for (it in sessions) db.forget(
            db.rows(
                "SELECT record FROM session JOIN source ON source.id = source WHERE name = ? AND type = ? AND start = ? AND end = ? AND title = ?",
                source, it.type.id, it.start, it.end, it.title,
            ) { getLong(0) },
        )
    }

    /** The same for one measurement on the scale. */
    fun delete(measurement: Measurement) = inTransaction { db ->
        db.forget(
            db.rows(
                "SELECT DISTINCT record FROM sample JOIN source ON source.id = source WHERE type IN ($BODY) AND start = ? AND name = ?",
                measurement.time, measurement.source,
            ) { getLong(0) },
        )
    }

    /** Everything measured on the scale on one day, from all sources. */
    fun measurements(day: LocalDate): List<Measurement> = readableDatabase.rows(
        "SELECT name, start, offset_s, type, value FROM sample $FROM_SOURCE WHERE type IN ($BODY) AND (start / 1000 + offset_s) / 86400 = ? ORDER BY start",
        day.toEpochDay(),
    ) { Triple(getString(0), getLong(1), getInt(2)) to (Metric.entries.first { it.id == getInt(3) } to getDouble(4)) }
        .groupBy({ it.first }, { it.second }).map { (key, values) -> Measurement(key.first, key.second, key.third, values.toMap()) }

    /** Whose measurements openScale's are. Null before the first reading. */
    fun person(): Person? = people("name = '$OPEN_SCALE'").firstOrNull()

    private fun people(where: String): List<Person> = readableDatabase.rows("SELECT person FROM source WHERE person IS NOT NULL AND $where") {
        Person(getString(0).substringBefore(' ').toLong(), getString(0).substringAfter(' '))
    }

    /**
     * From now on openScale's measurements are those of [person], one of the
     * [people] there. If it was somebody else before, the measurements until now
     * are put aside under another source name, which no screen shows, until that
     * person is chosen again.
     */
    fun setPerson(person: Person, people: List<Person>) = inTransaction { db ->
        val before = person()
        // Of those stored, who this can be. The name says more than the number here too.
        val stored = people("true").filter { it.among(people) == person }
        val back = stored.find { it == person } ?: stored.find { it.name == person.name } ?: stored.firstOrNull()
        if (before != null && back != before) {
            db.execSQL("UPDATE source SET name = ? WHERE name = ?", arrayOf(aside(before), OPEN_SCALE))
            if (back != null) db.execSQL("UPDATE source SET name = ? WHERE name = ?", arrayOf(OPEN_SCALE, aside(back)))
        }
        db.execSQL("INSERT OR IGNORE INTO source (name) VALUES (?)", arrayOf(OPEN_SCALE))
        db.execSQL("UPDATE source SET person = ? WHERE name = ?", arrayOf("${person.id} ${person.name}", OPEN_SCALE))
    }

    private fun aside(person: Person) = "$OPEN_SCALE$ASIDE${person.id} ${person.name}"

    fun progress(path: String): Progress? =
        readableDatabase.rows("SELECT token, read_at, history, error FROM progress WHERE path = ?", path) {
            Progress(getString(0), getLong(1), getInt(2) == 1, getString(3))
        }.firstOrNull()

    fun save(path: String, progress: Progress) = writableDatabase.execSQL(
        "INSERT OR REPLACE INTO progress VALUES (?, ?, ?, ?, ?)",
        arrayOf<Any?>(path, progress.token, progress.readAt, if (progress.history) 1 else 0, progress.error),
    )

    /** One value per day and source: steps added up, HRV averaged, otherwise the last value of the day. */
    fun days(metric: Metric, since: Long): List<DayValue> {
        val value = when (metric) {
            Metric.STEPS -> "sum(value)"
            Metric.HRV, Metric.HEART_RATE -> "avg(value)"
            else -> "value"
        }
        // HRV is measured at night: what comes after 18:00 belongs to the next day.
        val shift = if (metric == Metric.HRV) 6 * HOUR / 1000 else 0
        return readableDatabase.rows(
            "SELECT (start / 1000 + offset_s + $shift) / 86400 AS day, name, $value, max(start) " +
                "FROM sample $FROM_SOURCE WHERE type = ? AND start >= ? GROUP BY day, source",
            metric.id, since,
        ) { DayValue(LocalDate.ofEpochDay(getLong(0)), getString(1), getDouble(2)) }
    }

    /** Heart rate in a stretch of time, from one source. */
    fun heartRate(from: Long, to: Long): List<Sample> = readableDatabase.rows(
        "SELECT name, start, end, offset_s, value FROM sample $FROM_SOURCE WHERE type = ? AND start >= ? AND start < ? ORDER BY start",
        Metric.HEART_RATE.id, from, to,
    ) { getString(0) to Sample(Metric.HEART_RATE, getLong(1), getLong(2), getInt(3), getDouble(4)) }
        .groupBy({ it.first }, { it.second }).minByOrNull { rank(it.key) }?.value.orEmpty()

    /** Newest first, with their sources. */
    fun sessions(type: SessionType, since: Long, limit: Int = -1): List<Pair<String, Session>> = readableDatabase.rows(
        "SELECT name, start, end, offset_s, title, stages FROM session $FROM_SOURCE WHERE type = ? AND end >= ? ORDER BY end DESC LIMIT $limit",
        type.id, since,
    ) { getString(0) to Session(type, getLong(1), getLong(2), getInt(3), getString(4), decodeStages(getString(5), getLong(1))) }

    fun delivered(metric: Metric): List<Delivered> = delivered("sample", metric.id)

    fun delivered(type: SessionType): List<Delivered> = delivered("session", type.id)

    private fun delivered(table: String, type: Int) = readableDatabase.rows(
        "SELECT name, count(*), max(end) FROM $table $FROM_SOURCE WHERE type = ? GROUP BY source ORDER BY 3 DESC", type,
    ) { Delivered(getString(0), getInt(1), getLong(2)) }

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
     * that share some time with [record]. Only for sessions and steps: other
     * values have one moment, and the same moment is stored once anyway.
     */
    private fun SQLiteDatabase.overlapping(record: Long, state: Int): List<Long> = listOf(
        "session" to "",
        // Without the lower limit, each record would be compared with all older ones. A calendar day can have 25 hours.
        "sample" to "AND mine.type = ${Metric.STEPS.id} AND other.start > mine.start - ${48 * HOUR}",
    ).flatMap { (table, limit) ->
        rows(
            "SELECT DISTINCT other.record FROM $table mine JOIN $table other ON other.type = mine.type AND other.source = mine.source " +
                "AND other.start < mine.end AND other.end > mine.start AND other.record != mine.record $limit " +
                "JOIN record ON record.id = other.record WHERE mine.record = ? AND state = ?",
            record, state,
        ) { getLong(0) }
    }

    private fun SQLiteDatabase.idOf(find: String, insert: String, vararg values: Any): Long =
        rows(find, *values) { getLong(0) }.firstOrNull() ?: run {
            execSQL(insert, values)
            rows("SELECT last_insert_rowid()") { getLong(0) }.single()
        }

    private fun <T> SQLiteDatabase.rows(sql: String, vararg values: Any, row: Cursor.() -> T): List<T> =
        rawQueryWithFactory({ _, driver, table, query ->
            // rawQuery binds everything as text, which does not match numbers in expressions.
            values.forEachIndexed { i, it -> if (it is Number) query.bindLong(i + 1, it.toLong()) else query.bindString(i + 1, it.toString()) }
            android.database.sqlite.SQLiteCursor(driver, table, query)
        }, sql, null, "").use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.row()) } }

    private fun <T> inTransaction(work: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return work(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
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
        const val FROM_SOURCE = "JOIN source ON source.id = source AND name NOT LIKE '%$ASIDE%'"
        val BODY = listOf(Metric.WEIGHT, Metric.BODY_FAT, Metric.MUSCLE).joinToString { "${it.id}" }

        const val SCHEMA = """
            CREATE TABLE source (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE, person TEXT);
            CREATE TABLE record (
              id INTEGER PRIMARY KEY, record_id TEXT NOT NULL, source INTEGER NOT NULL, state INTEGER NOT NULL DEFAULT 0, UNIQUE (record_id, source)
            );
            CREATE TABLE sample (
              type INTEGER NOT NULL, start INTEGER NOT NULL, source INTEGER NOT NULL, end INTEGER NOT NULL,
              offset_s INTEGER NOT NULL, value REAL NOT NULL, record INTEGER NOT NULL,
              PRIMARY KEY (type, start, source)
            ) WITHOUT ROWID;
            CREATE INDEX sample_record ON sample (record);
            CREATE TABLE session (
              record INTEGER PRIMARY KEY, type INTEGER NOT NULL, source INTEGER NOT NULL, start INTEGER NOT NULL,
              end INTEGER NOT NULL, offset_s INTEGER NOT NULL, title TEXT NOT NULL, stages TEXT NOT NULL
            );
            CREATE INDEX session_time ON session (type, end);
            CREATE TABLE progress (
              path TEXT PRIMARY KEY, token TEXT, read_at INTEGER NOT NULL, history INTEGER NOT NULL, error TEXT
            ) WITHOUT ROWID
        """
    }
}
