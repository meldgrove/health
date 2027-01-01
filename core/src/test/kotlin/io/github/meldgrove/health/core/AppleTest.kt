package io.github.meldgrove.health.core

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** All files and values here are invented. */
class AppleTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val watch = "$APPLE/Ada's Apple Watch"
    private fun local(text: String, zone: ZoneId = berlin) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> for ((name, text) in files) { zip.putNextEntry(ZipEntry("apple_health_export/$name")); zip.write(text.toByteArray()) } }
    }.toByteArray()

    /** As Apple writes it, with a description of the format at the top. All times have the offset of the moment it was made. */
    private fun xml(body: String, made: String = "2026-05-31 17:10:00 +0200") = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE HealthData [
<!-- Somebody's export -->
<!ELEMENT HealthData (ExportDate,Me,(Record|Workout)*)>
<!ATTLIST Record
  type CDATA #REQUIRED
>
]>
<HealthData locale="de_DE">
 <ExportDate value="$made"/>
$body
</HealthData>
"""

    private fun one(type: String, start: String, value: String, unit: String = "", end: String = start, source: String = "Ada&apos;s Apple\u00a0Watch", inside: String = "") =
        " <Record type=\"$type\" sourceName=\"$source\" device=\"&lt;&lt;HKDevice: 0x1&gt;, name:Apple Watch&gt;\" unit=\"$unit\" creationDate=\"$start\" startDate=\"$start\" endDate=\"$end\" value=\"$value\"" +
            if (inside.isEmpty()) "/>\n" else ">\n$inside </Record>\n"

    private fun number(type: String, start: String, value: String, unit: String, end: String = start, inside: String = "") = one("HKQuantityTypeIdentifier$type", start, value, unit, end, inside = inside)
    private fun sleep(kind: String, from: String, to: String, source: String = "Ada&apos;s Apple\u00a0Watch", inside: String = "") =
        one("HKCategoryTypeIdentifierSleepAnalysis", "$from +0200", "HKCategoryValueSleepAnalysis$kind", end = "$to +0200", source = source, inside = inside)

    private fun read(file: ByteArray) = buildList { Apple(file.inputStream(), berlin).read(::add) }
    private fun read(body: String) = read(zip("export.xml" to xml(body)))
    private fun List<Record>.samples(metric: Metric) = flatMap { it.samples }.filter { it.metric == metric }

    @Test
    fun `each value gets its moment, its unit and the time zone of the person`() {
        val records = read(
            // 9:00 in winter, written in summer time.
            number("HeartRate", "2026-01-05 10:00:00 +0200", "61", "count/min") + number("HeartRate", "2026-01-04 10:00:00 +0200", "60", "count/min") + number("HeartRate", "2026-01-05 09:00:00 +0200", "62.5", "count/min") +
                number("OxygenSaturation", "2026-05-01 03:00:00 +0200", "0.5", "%") + number("BodyMass", "2026-05-01 08:00:00 +0200", "100", "lb") +
                number("BodyFatPercentage", "2026-05-01 08:00:00 +0200", "0.25", "%") + number("AppleSleepingWristTemperature", "2026-05-01 00:00:00 +0200", "95", "degF", "2026-05-01 06:00:00 +0200") +
                number("HeartRateVariabilitySDNN", "2026-05-01 01:00:00 +0200", "50", "ms", "2026-05-01 01:01:00 +0200", "  <HeartRateVariabilityMetadataList>\n   <InstantaneousBeatsPerMinute bpm=\"60\" time=\"1:00:00\"/>\n  </HeartRateVariabilityMetadataList>\n") +
                number("BasalEnergyBurned", "2026-05-01 01:00:00 +0200", "50", "kcal") + number("BodyMass", "2026-05-02 08:00:00 +0200", "0", "kg") + number("RestingHeartRate", "2026-05-02 08:00:00 +0200", "50", "per moon"),
        )
        val beats = records.filter { it.samples.first().metric == Metric.HEART_RATE }
        assertEquals("one record per day, in the order of time", listOf(listOf(60.0), listOf(62.5, 61.0)), beats.map { day -> day.samples.map { it.value } })
        assertEquals(Sample(Metric.HEART_RATE, local("2026-01-05T09:00"), local("2026-01-05T09:00"), 3600, 61.0), beats[1].samples[1])
        fun value(metric: Metric) = records.samples(metric).single().value
        assertEquals(50.0, value(Metric.OXYGEN_SATURATION), 1e-9)
        assertEquals(45.359237, value(Metric.WEIGHT), 1e-9)
        assertEquals(25.0, value(Metric.BODY_FAT), 1e-9)
        assertEquals(35.0, value(Metric.SKIN_TEMPERATURE), 1e-9)
        assertEquals(50.0, value(Metric.HRV_SDNN), 1e-9)
        assertEquals("nothing that the app can't use, in a unit it doesn't know, or that is 0", 7, records.size)
        assertEquals(setOf(watch), records.map { it.source }.toSet())
        assertEquals(setOf(local("2026-05-31T17:10")), records.map { it.version }.toSet())
    }

    @Test
    fun `steps keep their stretches, and of two with the same start the longer one`() {
        val steps = read(
            number("StepCount", "2026-05-01 10:00:00 +0200", "20", "count", "2026-05-01 10:05:00 +0200") + number("StepCount", "2026-05-01 10:00:00 +0200", "90", "count", "2026-05-01 10:10:00 +0200"),
        ).samples(Metric.STEPS).single()
        assertEquals(Sample(Metric.STEPS, local("2026-05-01T10:00"), local("2026-05-01T10:10"), 7200, 90.0), steps)
    }

    @Test
    fun `what was typed in does not look measured`() {
        val typed = "  <MetadataEntry key=\"HKWasUserEntered\" value=\"1\"/>\n"
        val records = read(number("BodyMass", "2026-05-01 08:00:00 +0200", "70", "kg", inside = typed) + number("BodyMass", "2026-05-01 09:00:00 +0200", "71", "kg"))
        assertEquals(listOf(true, false), records.map { isManual(it.source) })
    }

    @Test
    fun `stretches of sleep become nights`() {
        val records = read(
            sleep("InBed", "2026-05-01 22:00:00", "2026-05-02 08:00:00") +
                sleep("AsleepDeep", "2026-05-01 23:30:00", "2026-05-02 01:00:00") + sleep("AsleepCore", "2026-05-01 23:00:00", "2026-05-01 23:30:00") +
                sleep("Awake", "2026-05-02 01:00:00", "2026-05-02 01:10:00") + sleep("AsleepREM", "2026-05-02 01:10:01", "2026-05-02 02:00:00") +
                // Nobody saw what was in between.
                sleep("AsleepCore", "2026-05-02 02:00:20", "2026-05-02 06:00:00") +
                sleep("InBed", "2026-05-02 23:00:00", "2026-05-03 07:00:00", "A Phone"),
        )
        val (first, second) = records.flatMap { it.sessions }
        fun at(time: String) = local("2026-05-${if (time > "12") "01" else "02"}T$time")
        assertEquals(Session(SessionType.SLEEP, at("23:00"), at("02:00"), 7200, stages = listOf(
            Stage(StageKind.LIGHT, at("23:00"), at("23:30")), Stage(StageKind.DEEP, at("23:30"), at("01:00")), Stage(StageKind.AWAKE, at("01:00"), at("01:10")), Stage(StageKind.REM, at("01:10") + 1000, at("02:00")),
        )), first)
        assertEquals(at("02:00") + 20_000 to at("06:00"), second.start to second.end)
        assertEquals("time in bed is no sleep", 2, records.size)
        val night = Night.of(records.flatMap { record -> record.sessions.map { record.source to it } }).values.single()
        assertEquals(7 * HOUR - 10 * MINUTE - 20_000, night.asleep)
    }

    @Test
    fun `where a whole night and its parts overlap, the parts count`() {
        val session = read(sleep("Asleep", "2026-05-02 00:00:00", "2026-05-02 06:00:00") + sleep("Awake", "2026-05-02 03:00:00", "2026-05-02 03:30:00")).single().sessions.single()
        val start = local("2026-05-02T00:00")
        assertEquals(listOf(Stage(StageKind.ASLEEP, start, start + 3 * HOUR), Stage(StageKind.AWAKE, start + 3 * HOUR, start + 3 * HOUR + 30 * MINUTE), Stage(StageKind.ASLEEP, start + 3 * HOUR + 30 * MINUTE, start + 6 * HOUR)), session.stages)
    }

    @Test
    fun `a night abroad has the time zone of that place`() {
        val zone = "  <MetadataEntry key=\"HKTimeZone\" value=\"America/New_York\"/>\n"
        val session = read(sleep("AsleepCore", "2026-05-02 05:00:00", "2026-05-02 12:00:00", inside = zone)).single().sessions.single()
        assertEquals(listOf(-4 * 3600, -4 * 3600), listOf(session.startOffset, session.offset))
        assertEquals(local("2026-05-01T23:00", ZoneId.of("America/New_York")), session.start)
    }

    @Test
    fun `activities have a type, a distance and calories, in the old and in the new form`() {
        fun workout(kind: String, more: String, inside: String, minute: Int = 0, end: Int = 30) =
            " <Workout workoutActivityType=\"HKWorkoutActivityType$kind\" duration=\"${end - minute}\" durationUnit=\"min\" $more sourceName=\"Rower\" startDate=\"2026-05-01 18:0$minute:00 +0200\" endDate=\"2026-05-01 18:$end:00 +0200\"" + if (inside.isEmpty()) "/>\n" else ">\n$inside </Workout>\n"
        fun sum(type: String, value: String, unit: String) = "  <WorkoutStatistics type=\"HKQuantityTypeIdentifier$type\" startDate=\"2026-05-01 18:00:00 +0200\" endDate=\"2026-05-01 18:30:00 +0200\" sum=\"$value\" unit=\"$unit\"/>\n"
        val new = workout("Rowing", "", "  <MetadataEntry key=\"HKIndoorWorkout\" value=\"1\"/>\n" + sum("ActiveEnergyBurned", "418.4", "kJ") + sum("DistanceRowing", "6", "km") + sum("HeartRate", "9", "count/min"))
        val records = read(
            workout("Rowing", "", "", end = 20) + new + workout("Rowing", "", "", end = 25) +
                workout("Hiking", "totalDistance=\"1\" totalDistanceUnit=\"mi\" totalEnergyBurned=\"200\" totalEnergyBurnedUnit=\"kcal\"", "  <MetadataEntry key=\"HKElevationAscended\" value=\"1250 cm\"/>\n", 1) +
                workout("CoreTraining", "", "", 2),
        )
        fun Record.values() = samples.associate { it.metric to it.value }
        val row = records.single { it.recordId.endsWith("${local("2026-05-01T18:00")}") }
        assertEquals("of two with the same start the longer one", 3, records.size)
        assertEquals("with another end it is still the same one", row.recordId, read(workout("Rowing", "", "", end = 45)).single().recordId)
        assertEquals("$APPLE/Rower" to Session(SessionType.ACTIVITY, local("2026-05-01T18:00"), local("2026-05-01T18:30"), 7200, "Rowing machine"), row.source to row.sessions.single())
        assertEquals(mapOf(Metric.SPORT to Sport.ROWING_MACHINE.id.toDouble(), Metric.DISTANCE to 6000.0, Metric.ACTIVE_CALORIES to 100.0), row.values().mapValues { Math.round(it.value * 1e6) / 1e6 })
        assertEquals(mapOf(Metric.SPORT to Sport.HIKING.id.toDouble(), Metric.DISTANCE to 1609.344, Metric.ACTIVE_CALORIES to 200.0, Metric.ELEVATION_GAINED to 12.5), records.single { "Hiking" == it.sessions.single().title }.values())
        assertEquals(1, records.count { it.sessions.single().title == "Core training" })
    }

    @Test
    fun `an activity with the start of an earlier one begins as long before its end as it lasted`() {
        fun workout(end: String, minutes: Double, start: String = "2026-05-01 18:00:00") =
            " <Workout workoutActivityType=\"HKWorkoutActivityTypeYoga\" duration=\"$minutes\" durationUnit=\"min\" sourceName=\"Gym\" startDate=\"$start +0200\" endDate=\"$end +0200\"/>\n"
        fun times(body: String) = read(body).flatMap { it.sessions }.map { it.start to it.end }.sortedBy { it.second }
        fun at(time: String) = local("2026-05-$time")
        assertEquals(
            listOf(at("01T18:00") to at("01T18:08"), at("01T18:10") to at("01T18:30"), at("02T17:45") to at("02T18:15")),
            times(workout("2026-05-02 18:15:00", 30.0) + workout("2026-05-01 18:08:00", 8.0) + workout("2026-05-01 18:30:00", 20.0)),
        )
        assertEquals("the earlier one is not in the file", listOf(at("02T17:45") to at("02T18:15")), times(workout("2026-05-02 18:15:00", 30.0)))
        assertEquals("written twice, and rounded", 1, times(workout("2026-05-01 18:20:00", 20.0) + workout("2026-05-01 18:20:01", 20.0)).size)
        assertEquals("a pause", listOf(at("01T18:00") to at("01T20:00")), times(workout("2026-05-01 20:00:00", 60.0)))
    }

    @Test
    fun `the file is found under any name, and others are refused`() {
        val minutes = one("HKCategoryTypeIdentifierMindfulSession", "2026-05-01 08:00:00 +0200", "HKCategoryValueNotApplicable", end = "2026-05-01 08:10:00 +0200", source = "Calm")
        val session = read(zip("export_cda.xml" to "<ClinicalDocument/>", "workout-routes/a.gpx" to "<gpx/>", "Exportieren.xml" to xml(minutes))).single()
        assertEquals("$APPLE/Calm" to Session(SessionType.MINDFULNESS, local("2026-05-01T08:00"), local("2026-05-01T08:10"), 7200), session.source to session.sessions.single())
        fun problem(file: ByteArray) = assertThrows(FileProblem::class.java) { read(file) }.message
        val whole = zip("export.xml" to xml(number("HeartRate", "2026-01-05 10:00:00 +0200", "61", "count/min").repeat(50)))
        assertEquals("This is not an Apple Health export.", problem("no ZIP".toByteArray()))
        assertEquals("This is not an Apple Health export.", problem(zip("a.xml" to "<a><b/></a>")))
        assertEquals("This file is damaged or not complete.", problem(whole.copyOf(whole.size / 2)))
        assertEquals("This file is damaged or not complete.", problem(zip("export.xml" to xml(minutes).substringBefore("</HealthData>"))))
        assertEquals("This file is damaged or not complete.", problem(zip("export.xml" to xml(number("HeartRate", "yesterday", "61", "count/min")))))
    }

    @Test
    fun `trouble while storing is no trouble of the file`() {
        val file = zip("export.xml" to xml(number("HeartRate", "2026-01-05 10:00:00 +0200", "61", "count/min") + number("RestingHeartRate", "2026-01-05 10:00:00 +0200", "61", "count/min")))
        assertThrows(IllegalStateException::class.java) { Apple(file.inputStream(), berlin).read { error("the disk is full") } }
    }
}
