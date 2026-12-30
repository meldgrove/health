package io.github.meldgrove.health

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Metric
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

/** The database. How and why: docs/storage.md. A null [name] keeps it in memory, for tests. */
class Store(context: Context, name: String? = "health.db") : SQLiteOpenHelper(context, name, null, 1) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) = SCHEMA.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("No version before $new")

    /** Stores records, replacing earlier versions of the same ones. */
    fun put(records: List<Record>) = inTransaction { db ->
        for (record in records) {
            val source = db.idOf("SELECT id FROM source WHERE name = ?", "INSERT INTO source (name) VALUES (?)", record.source)
            val id = db.idOf(
                "SELECT id FROM record WHERE record_id = ? AND source = ?", "INSERT INTO record (record_id, source) VALUES (?, ?)",
                record.recordId, source,
            )
            db.clear(id)
            for (it in record.samples) db.execSQL(
                "INSERT OR REPLACE INTO sample VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(it.metric.id, it.start, source, it.end, it.offset, it.value, id),
            )
            for (it in record.sessions) db.execSQL(
                "INSERT OR REPLACE INTO session VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(id, it.type.id, source, it.start, it.end, it.offset, it.title, it.stages.encode(it.start)),
            )
        }
    }

    /**
     * Removes records the source has deleted. Returns the times that held heart
     * rate: another record may have the same readings, so they are read again.
     */
    fun delete(recordIds: List<String>): List<LongRange> = inTransaction { db ->
        recordIds.flatMap { recordId ->
            db.rows("SELECT id FROM record WHERE record_id = ?", recordId) { getLong(0) }.flatMap { id ->
                val lost = db.rows("SELECT min(start), max(start) FROM sample WHERE record = ? AND type = ?", id, Metric.HEART_RATE.id) {
                    if (isNull(0)) null else getLong(0)..getLong(1)
                }
                db.clear(id)
                db.execSQL("DELETE FROM record WHERE id = ?", arrayOf<Any>(id))
                lost.filterNotNull()
            }
        }
    }

    /** For a source without a list of changes: [records] is all it has. An empty list replaces nothing. */
    fun replace(source: String, records: List<Record>) {
        if (records.isEmpty()) return
        inTransaction { db ->
            for (table in listOf("sample", "session", "record")) {
                db.execSQL("DELETE FROM $table WHERE source = (SELECT id FROM source WHERE name = ?)", arrayOf(source))
            }
            put(records)
        }
    }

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
                "FROM sample JOIN source ON source.id = source WHERE type = ? AND start >= ? GROUP BY day, source",
            metric.id, since,
        ) { DayValue(LocalDate.ofEpochDay(getLong(0)), getString(1), getDouble(2)) }
    }

    /** Heart rate in a stretch of time, from one source. */
    fun heartRate(from: Long, to: Long): List<Sample> = readableDatabase.rows(
        "SELECT name, start, end, offset_s, value FROM sample JOIN source ON source.id = source WHERE type = ? AND start >= ? AND start < ? ORDER BY start",
        Metric.HEART_RATE.id, from, to,
    ) { getString(0) to Sample(Metric.HEART_RATE, getLong(1), getLong(2), getInt(3), getDouble(4)) }
        .groupBy({ it.first }, { it.second }).minByOrNull { rank(it.key) }?.value.orEmpty()

    /** Newest first, with their sources. */
    fun sessions(type: SessionType, since: Long, limit: Int = -1): List<Pair<String, Session>> = readableDatabase.rows(
        "SELECT name, start, end, offset_s, title, stages FROM session JOIN source ON source.id = source WHERE type = ? AND end >= ? ORDER BY end DESC LIMIT $limit",
        type.id, since,
    ) { getString(0) to Session(type, getLong(1), getLong(2), getInt(3), getString(4), decodeStages(getString(5), getLong(1))) }

    fun delivered(metric: Metric): List<Delivered> = delivered("sample", metric.id)

    fun delivered(type: SessionType): List<Delivered> = delivered("session", type.id)

    private fun delivered(table: String, type: Int) = readableDatabase.rows(
        "SELECT name, count(*), max(end) FROM $table JOIN source ON source.id = source WHERE type = ? GROUP BY source ORDER BY 3 DESC", type,
    ) { Delivered(getString(0), getInt(1), getLong(2)) }

    private fun SQLiteDatabase.clear(record: Long) {
        execSQL("DELETE FROM sample WHERE record = ?", arrayOf<Any>(record))
        execSQL("DELETE FROM session WHERE record = ?", arrayOf<Any>(record))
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
        const val SCHEMA = """
            CREATE TABLE source (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE);
            CREATE TABLE record (id INTEGER PRIMARY KEY, record_id TEXT NOT NULL, source INTEGER NOT NULL, UNIQUE (record_id, source));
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
