package io.github.meldgrove.health.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** All files and values here are invented. */
class ZeppTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun local(text: String) = LocalDateTime.parse(text).atZone(berlin).toInstant().toEpochMilli()
    private fun read(file: ByteArray, password: String = "secret") = buildList { Zepp(file, berlin).read(password, ::add) }
    private fun List<Record>.samples(metric: Metric) = flatMap { it.samples }.filter { it.metric == metric }

    @Test
    fun `minutes are counted from midnight, also when the clocks go back`() {
        val records = read(export(
            "HEARTRATE_AUTO" to "date,time,heartRate\n2026-10-24,01:00,50\n2026-10-25,01:00,51\n2026-10-25,03:00,52\n2026-10-25,24:59,53\n2026-10-26,00:00,54\n2026-10-26,00:01,0\n",
            "ACTIVITY_MINUTE" to "date,time,steps\n2026-10-24,09:30,80\n",
        ))
        assertEquals(listOf("2026-10-24T01:00", "2026-10-25T01:00", null, "2026-10-25T23:59", "2026-10-26T00:00").map { it?.let(::local) ?: (local("2026-10-25T01:00") + 2 * HOUR) }, records.samples(Metric.HEART_RATE).map { it.start })
        assertEquals("one record per day, and 0 is no heart rate", listOf(1, 3, 1, 1), records.map { it.samples.size })
        assertEquals(listOf(7200, 7200, 3600, 3600, 3600), records.samples(Metric.HEART_RATE).map { it.offset })
        val steps = records.samples(Metric.STEPS).single()
        assertEquals(listOf(local("2026-10-24T09:30"), local("2026-10-24T09:31")), listOf(steps.start, steps.end))
        assertEquals(setOf(ZEPP), records.map { it.source }.toSet())
    }

    @Test
    fun `a night finds its stages under the dates after its own`() {
        fun minutes(date: String, vararg stages: Pair<String, String>) = stages.joinToString("") { (time, stage) -> "$date,$time,$stage,,\n" }
        val head = "date,deepSleepTime,shallowSleepTime,wakeTime,start,stop,REMTime,naps\n"
        val naps = "\"[{\\\"start\\\":\\\"2026-10-25 12:00:00+0000\\\",\\\"end\\\":\\\"2026-10-25 12:00:09+0000\\\"}]\""
        val night = read(export(
            // From 23:58 to 3:01 on the clock that was not changed yet, here with one minute in each part that matters.
            "SLEEP" to head + "2026-10-25,2,1,1,2026-10-24 21:58:00+0000,2026-10-24 22:02:00+0000,0,$naps\n",
            "SLEEP_MINUTE" to "date,time,stage,hr,respiratory_rate\n" + minutes("2026-10-25", "23:58" to "DEEP", "23:59" to "DEEP", "00:00" to "REM") + minutes("2026-10-26", "00:00" to "LIGHT", "00:01" to "WAKE"),
        )).single().sessions.single()
        val start = local("2026-10-24T23:58")
        assertEquals(Session(SessionType.SLEEP, start, start + 4 * MINUTE, 7200, stages = listOf(
            Stage(StageKind.DEEP, start, start + 2 * MINUTE), Stage(StageKind.LIGHT, start + 2 * MINUTE, start + 3 * MINUTE), Stage(StageKind.AWAKE, start + 3 * MINUTE, start + 4 * MINUTE),
        )), night)

        val others = read(export(
            "SLEEP" to head +
                "2026-10-26,1,0,0,2026-10-25 22:59:00+0000,2026-10-25 23:00:00+0000,0,\n" + // the evening after the change
                "2026-10-27,0,0,0,2026-10-26 22:00:00+0000,2026-10-27 04:00:00+0000,0,\n" +
                "2026-10-28,0,0,0,2026-10-27 04:00:00+0000,2026-10-27 04:00:00+0000,0,\n" +
                "2026-10-29,5,0,0,2026-10-28 22:00:00+0000,2026-10-28 22:05:00+0000,0,\n" +
                "2026-10-25,360,0,20,2026-10-24 21:58:00+0000,2026-10-25 04:18:00+0000,0,\n" +
                "2026-10-30,0,0,60,2026-10-29 22:00:00+0000,2026-10-29 23:00:00+0000,0,\n",
            "SLEEP_MINUTE" to "date,time,stage,hr,respiratory_rate\n" + minutes("2026-10-26", "23:59" to "DEEP") + minutes("2026-10-29", "23:00" to "DEEP"),
        )).flatMap { it.sessions }
        assertEquals("a night without stages is a night, one without a length is none", 5, others.size)
        assertEquals(listOf(StageKind.DEEP), others[0].stages.map { it.kind })
        assertEquals(emptyList<Stage>(), others[1].stages)
        assertEquals("stages that do not add up to what the night says are left out", emptyList<Stage>(), others[2].stages)
        assertEquals("only how long somebody was awake", listOf(20 * MINUTE), others[3].stages.filter { it.kind == StageKind.AWAKE_SOMETIME }.map { it.length })
        assertEquals(StageKind.AWAKE, others[4].stages.single().kind)
        assertEquals("nobody slept", emptyMap<LocalDate, Night>(), Night.of(listOf(ZEPP to others[4])))
        assertEquals("the clocks were changed during the night", 7200 to 3600, others[3].startOffset to others[3].offset)
    }

    @Test
    fun `weights, and the newest HRV and resting heart rate of each day`() {
        val weights = read(export("BODY" to "time,weight,height,bmi,fatRate\n2026-07-01 05:00:00+0000,80.5,180.0,24.8,null\n2026-07-02 05:00:00+0000,0.0,180.0,0.0,null\n")).samples(Metric.WEIGHT)
        fun version(date: Int, time: Int) = read(export("BODY" to "time,weight\n2026-07-01 05:00:00+0000,80.5\n", made = (date shl 16) + time)).single().version
        assertTrue("a later export counts as newer", version(0x5d21, 9) > version(0x5d20, 0xbf7d))
        assertEquals(listOf(local("2026-07-01T07:00") to 80.5), weights.map { it.start to it.value })

        fun day(time: Long, update: Int, hrv: Int, resting: Int) = """{"timestamp":1,"value":{"timestamp":$time,"timestampUpdate":$update,"sleepHRV":$hrv,"sleepRHR":$resting,"timezoneId":"Europe/Berlin"}}"""
        val one = local("2026-07-01T00:00")
        val two = local("2026-07-02T00:00")
        val daily = read("""{"streams":{"hrv_sdnn/real_data":{"items":[]},"readiness/watch_score":{"items":[${day(one, 2, 45, 52)},${day(one, 1, 40, 50)},${day(two, 1, 0, 53)}]}}}""".toByteArray(), "")
        assertEquals(listOf(one to 45.0), daily.samples(Metric.HRV).map { it.start to it.value })
        assertEquals(listOf(2L, 1L), daily.map { it.version })
        assertEquals(listOf(one to 52.0, two to 53.0), daily.samples(Metric.RESTING_HEART_RATE).map { it.start to it.value })
        assertTrue("SDNN is never mixed in", daily.samples(Metric.HRV_SDNN).isEmpty())
    }

    @Test
    fun `what can't be read says why`() {
        val file = export("BODY" to "time,weight\n2026-07-01 05:00:00+0000,80.5\n")
        fun problem(file: ByteArray, password: String = "secret") = assertThrows(ZeppProblem::class.java) { read(file, password) }
        assertTrue(Zepp(file, berlin).needsPassword)
        assertTrue(problem(file, "wrong").password)
        assertTrue(problem(file, "").password)
        val unknown = "This is not a Zepp export."
        assertEquals(unknown, problem("hello".toByteArray()).message)
        assertEquals(unknown, problem("""{"streams":{}}""".toByteArray()).message)
        assertEquals(unknown, problem(export("PHOTOS" to "a\n")).message)
        assertEquals(unknown, problem(export("BODY" to "a,b\n1,2\n")).message)
        val damaged = "This file is damaged or not complete."
        assertEquals(damaged, problem(file.copyOf(file.size / 2)).message)
        assertEquals("changed in the middle", damaged, problem(file.copyOf().also { it[30 + "BODY/BODY_1.csv".length + 11 + 20]++ }).message)
        assertEquals(damaged, problem(export("BODY" to "time,weight\nyesterday,80.5\n")).message)
    }

    /** A ZIP as Zepp makes it: WinZip AES with 256 bits, a folder and a file per table, and the sizes only at the end. */
    private fun export(vararg tables: Pair<String, String>, made: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        val list = ByteArrayOutputStream()
        fun bytes(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
        val extra = bytes(11) { putShort(0x9901.toShort()); putShort(7); putShort(2); put("AE".toByteArray()); put(3); putShort(8) }
        for ((table, text) in tables) {
            val name = "$table/${table}_1.csv".toByteArray()
            val salt = ByteArray(16) { (it * 7).toByte() }
            val keys = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec("secret".toCharArray(), salt, 1000, 66 * 8)).encoded
            val zipped = ByteArrayOutputStream().also { to -> DeflaterOutputStream(to, Deflater(9, true)).use { it.write("\uFEFF$text".toByteArray()) } }.toByteArray()
            val cipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys, 0, 32, "AES")) }
            val sealed = zipped.toList().chunked(16).flatMapIndexed { i, block -> cipher.doFinal(bytes(16) { putLong(i + 1L) }).zip(block) { a, b -> (a.toInt() xor b.toInt()).toByte() } }.toByteArray()
            val mac = Mac.getInstance("HmacSHA1").run { init(SecretKeySpec(keys, 32, 32, "HmacSHA1")); doFinal(sealed) }.copyOf(10)
            val content = salt + keys.copyOfRange(64, 66) + sealed + mac
            val at = out.size()
            out.write(bytes(30) { putInt(0x04034b50); putShort(20); putShort(9); putShort(99); putShort(26, name.size.toShort()); putShort(28, 11) } + name + extra + content)
            list.write(bytes(46) { putInt(0x02014b50); putShort(8, 9); putShort(10, 99); putInt(12, made); putInt(20, content.size); putShort(28, name.size.toShort()); putShort(30, 11); putInt(42, at) } + name + extra)
        }
        val at = out.size()
        out.write(list.toByteArray() + bytes(22) { putInt(0x06054b50); putShort(8, tables.size.toShort()); putShort(10, tables.size.toShort()); putInt(12, list.size()); putInt(16, at) })
        return out.toByteArray()
    }
}
