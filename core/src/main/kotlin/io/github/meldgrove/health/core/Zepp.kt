package io.github.meldgrove.health.core

import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

class ZeppProblem(message: String, val password: Boolean = false) : FileProblem(message)

/**
 * What can be taken from the files of a Zepp account: the export, a ZIP with a password, and
 * its daily HRV and resting heart rate as JSON. How they count time: docs/zepp.md.
 * [zone] is where the person lived then, because the export does not say it.
 */
class Zepp(private val file: ByteArray, private val zone: ZoneId) {
    val needsPassword = file.size > 4 && file[0] == 'P'.code.toByte() && file[1] == 'K'.code.toByte()

    /** Hands over one record per day and type, or per night and weight. The same file always gives the same ids. Throws a [ZeppProblem]. */
    fun read(password: String = "", onRecord: (Record) -> Unit) {
        val records = reading { if (needsPassword) export(Zip(file, password)) else daily() }.iterator()
        while (reading { records.hasNext() }) onRecord(reading { records.next() })
    }

    /** Whatever does not look like an export ends here, but no trouble of the one who takes the records. */
    private fun <T> reading(work: () -> T): T = try {
        work()
    } catch (e: ZeppProblem) {
        throw e
    } catch (_: RuntimeException) {
        throw ZeppProblem(DAMAGED)
    } catch (_: IOException) {
        throw ZeppProblem(DAMAGED)
    }

    private fun export(zip: Zip): Sequence<Record> {
        if (TABLES.none { it in zip.names }) throw ZeppProblem(UNKNOWN)
        zip.check()
        return (minutes(zip, "HEARTRATE_AUTO", "heartRate", Metric.HEART_RATE, 0) + minutes(zip, "ACTIVITY_MINUTE", "steps", Metric.STEPS, MINUTE) + nights(zip) + weights(zip))
            .map { it.copy(version = zip.made) }
    }

    private fun midnight(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun offset(time: Long) = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds

    /** A table with a value for some minutes of a day. They are counted from midnight, so the day on which the clocks go back has a 24:00. */
    private fun minutes(zip: Zip, table: String, column: String, metric: Metric, length: Long): Sequence<Record> = sequence {
        var date = ""
        var midnight = 0L
        var samples = mutableListOf<Sample>()
        for (row in zip.rows(table, "date", "time", column)) {
            if (row[0] != date) {
                if (samples.isNotEmpty()) yield(Record(ZEPP, "$table $date", samples))
                date = row[0]
                midnight = midnight(LocalDate.parse(date))
                samples = mutableListOf()
            }
            val value = row[2].toDoubleOrNull()?.takeIf { it > 0 } ?: continue
            val start = midnight + minuteOf(row[1]) * MINUTE
            samples += Sample(metric, start, start + length, offset(start), value)
        }
        if (samples.isNotEmpty()) yield(Record(ZEPP, "$table $date", samples))
    }

    private fun nights(zip: Zip): Sequence<Record> = sequence {
        // For each date the stage of every minute, 0 where there is none.
        val minutes = HashMap<String, ByteArray>()
        for ((date, time, stage) in zip.rows("SLEEP_MINUTE", "date", "time", "stage")) {
            val kind = STAGES[stage] ?: continue
            minutes.getOrPut(date) { ByteArray(DAY) }.let { day -> minuteOf(time).let { if (it < DAY) day[it] = kind.code.code.toByte() } }
        }
        for (row in zip.rows("SLEEP", "date", "start", "stop", "deepSleepTime", "shallowSleepTime", "REMTime", "wakeTime")) {
            val date = LocalDate.parse(row[0])
            val start = timeOf(row[1])
            val end = timeOf(row[2])
            if (end <= start) continue
            val midnight = midnight(date)
            // Every minute carries the date after its own.
            val evening = minutes["$date"]
            val morning = minutes["${date.plusDays(1)}"]
            val kinds = (0 until ((end - start) / MINUTE).toInt()).map { i ->
                val minute = (start - midnight).floorDiv(MINUTE).toInt() + i
                val code = if (minute < 0) evening?.getOrNull(DAY + minute) else morning?.getOrNull(minute)
                StageKind.entries.find { it.code.code == code?.toInt() }
            }
            val fits = listOf(StageKind.DEEP, StageKind.LIGHT, StageKind.REM, StageKind.AWAKE).zip(row.drop(3)).all { (kind, sum) -> kinds.count { it == kind } == sum.toIntOrNull() }
            // Without the minutes only the night itself says how long somebody was awake.
            val awake = (row.last().toIntOrNull() ?: 0) * MINUTE
            val stages = if (fits) stages(kinds, start) else if (awake in 1..end - start) listOf(Stage(if (awake == end - start) StageKind.AWAKE else StageKind.AWAKE_SOMETIME, start, start + awake)) else emptyList()
            yield(Record(ZEPP, "SLEEP ${row[1]}", sessions = listOf(Session(SessionType.SLEEP, start, end, offset(end), stages = stages, startOffset = offset(start)))))
        }
    }

    private fun stages(kinds: List<StageKind?>, start: Long): List<Stage> {
        val all = mutableListOf<Stage>()
        kinds.forEachIndexed { i, kind ->
            val from = start + i * MINUTE
            val last = all.lastOrNull()
            if (kind != null) if (last?.kind == kind && last.end == from) all[all.lastIndex] = last.copy(end = from + MINUTE) else all += Stage(kind, from, from + MINUTE)
        }
        return all
    }

    private fun weights(zip: Zip): Sequence<Record> = zip.rows("BODY", "time", "weight").mapNotNull { (text, weight) ->
        val time = timeOf(text)
        weight.toDoubleOrNull()?.takeIf { it > 0 }?.let { Record(ZEPP, "BODY $text", listOf(Sample(Metric.WEIGHT, time, time, offset(time), it))) }
    }

    /** What Zepp measured in each night: one HRV and one resting heart rate. */
    private fun daily(): Sequence<Record> {
        val streams = try { (Json.parseToJsonElement(file.decodeToString()) as? JsonObject)?.get("streams") as? JsonObject } catch (_: SerializationException) { null }
        val items = (streams?.get("readiness/watch_score") as? JsonObject)?.get("items") as? JsonArray ?: throw ZeppProblem(UNKNOWN)
        fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.doubleOrNull
        // A day is listed again each time it was worked out again.
        val days = items.mapNotNull { (it as? JsonObject)?.get("value") as? JsonObject }
            .groupBy { (it["timestamp"] as? JsonPrimitive)?.longOrNull }.mapValues { (_, all) -> all.maxBy { it.number("timestampUpdate") ?: 0.0 } }
        return days.asSequence().mapNotNull { (midnight, value) ->
            if (midnight == null) return@mapNotNull null
            val there = try { (value["timezoneId"] as? JsonPrimitive)?.contentOrNull?.let(ZoneId::of) } catch (_: DateTimeException) { null } ?: zone
            val offset = there.rules.getOffset(Instant.ofEpochMilli(midnight)).totalSeconds
            val samples = listOf(Metric.HRV to "sleepHRV", Metric.RESTING_HEART_RATE to "sleepRHR").mapNotNull { (metric, name) ->
                value.number(name)?.takeIf { it > 0 }?.let { Sample(metric, midnight, midnight, offset, it) }
            }
            samples.takeIf { it.isNotEmpty() }?.let { Record(ZEPP, "readiness $midnight", it, version = value.number("timestampUpdate")?.toLong() ?: 0) }
        }
    }

    private companion object {
        const val DAMAGED = "This file is damaged or not complete."
        const val UNKNOWN = "This is not a Zepp export."
        const val DAY = 24 * 60
        val TABLES = listOf("HEARTRATE_AUTO", "ACTIVITY_MINUTE", "SLEEP", "BODY")
        val STAGES = mapOf("DEEP" to StageKind.DEEP, "LIGHT" to StageKind.LIGHT, "REM" to StageKind.REM, "WAKE" to StageKind.AWAKE)
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ssxx")

        fun minuteOf(time: String) = time.substringBefore(':').toInt() * 60 + time.substringAfter(':').toInt()
        fun timeOf(text: String) = OffsetDateTime.parse(text, TIME).toInstant().toEpochMilli()
    }

    /** A ZIP with the AES encryption of WinZip, which Java can't open. Each table is a CSV file in a folder of its own. */
    private class Zip(private val file: ByteArray, password: String) {
        private class Entry(val start: Int, val size: Int, val strength: Int)

        private val secret = SecretKeySpec(password.ifEmpty { " " }.toByteArray(), "HmacSHA1")
        private val bytes = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        private fun short(at: Int) = bytes.getShort(at).toInt() and 0xffff

        /** When its newest file was made: a number that only grows. */
        var made = 0L
            private set

        private val entries: Map<String, Entry> = buildMap {
            val end = (file.size - 22 downTo 0).firstOrNull { bytes.getInt(it) == 0x06054b50 } ?: throw ZeppProblem(DAMAGED)
            var at = bytes.getInt(end + 16)
            repeat(short(end + 10)) {
                val name = String(file, at + 46, short(at + 28))
                val extra = at + 46 + name.toByteArray().size
                val header = bytes.getInt(at + 42)
                if (name.endsWith(".csv")) {
                    // Method 99: the real one and the length of the key are in a field of its own.
                    var field = extra
                    while (field < extra + short(at + 30) && short(field) != 0x9901) field += 4 + short(field + 2)
                    if (short(at + 10) != 99 || field >= extra + short(at + 30) || short(field + 9) != 8) throw ZeppProblem(UNKNOWN)
                    made = maxOf(made, short(at + 14) * 0x10000L + short(at + 12))
                    put(name.substringBefore('/'), Entry(header + 30 + short(header + 26) + short(header + 28), bytes.getInt(at + 20), file[field + 8].toInt()))
                }
                at = extra + short(at + 30) + short(at + 32)
            }
        }
        val names get() = entries.keys

        /** Whether the password opens the file. */
        fun check() { entries.values.forEach(::keys) }

        private fun keys(entry: Entry): ByteArray {
            val length = 8 * (entry.strength + 1)
            val salt = file.copyOfRange(entry.start, entry.start + length / 2)
            val keys = derive(salt, 2 * length + 2)
            val right = (0..1).all { keys[2 * length + it] == file[entry.start + length / 2 + it] }
            if (!right) throw ZeppProblem("This password does not open the file.", password = true)
            return keys
        }

        /** PBKDF2, 1000 rounds. */
        private fun derive(salt: ByteArray, size: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA1").apply { init(secret) }
            return (1..(size + 19) / 20).map { block ->
                var round = mac.doFinal(salt + ByteBuffer.allocate(4).putInt(block).array())
                val sum = round.copyOf()
                repeat(999) {
                    round = mac.doFinal(round)
                    for (i in sum.indices) sum[i] = (sum[i].toInt() xor round[i].toInt()).toByte()
                }
                sum
            }.reduce(ByteArray::plus).copyOf(size)
        }

        private fun open(entry: Entry): ByteArray {
            val keys = keys(entry)
            val length = 8 * (entry.strength + 1)
            val from = entry.start + length / 2 + 2
            val size = entry.start + entry.size - 10 - from
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(keys, length, length, "HmacSHA1")); update(file, from, size) }.doFinal()
            if (!MessageDigest.isEqual(mac.copyOf(10), file.copyOfRange(from + size, from + size + 10))) throw ZeppProblem(DAMAGED)
            // Java counts the blocks from the other end, so they are numbered here.
            val cipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys, 0, length, "AES")) }
            val blocks = ByteBuffer.allocate((size + 15) / 16 * 16).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until blocks.capacity() / 16) blocks.putInt(i * 16, i + 1)
            val plain = cipher.doFinal(blocks.array()).copyOf(size)
            for (i in plain.indices) plain[i] = (plain[i].toInt() xor file[from + i].toInt()).toByte()
            return plain
        }

        /** These columns of each row. Nothing if the table is missing. */
        fun rows(table: String, vararg columns: String): Sequence<List<String>> = sequence {
            val entry = entries[table] ?: return@sequence
            InflaterInputStream(ByteArrayInputStream(open(entry)), Inflater(true)).bufferedReader().useLines { lines ->
                var places: List<Int>? = null
                for (line in lines) {
                    if (line.isEmpty()) continue
                    // What is between quotes stands behind everything that is read.
                    val cells = line.removePrefix("\uFEFF").split(',')
                    if (places == null) places = columns.map { name -> cells.indexOf(name).also { if (it < 0) throw ZeppProblem(UNKNOWN) } }
                    else yield(places.map { cells[it] })
                }
            }
        }
    }
}
