package io.github.meldgrove.health.core

import java.io.File
import java.time.LocalDate
import java.util.Base64
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * App and server have to agree on the encryption and on what the numbers mean.
 * Both are tested against the files in vectors/. After a rule has changed,
 * WRITE_VECTORS=1 ./gradlew :core:test writes the results of this side again.
 */
class VectorsTest {
    private val folder = File(System.getProperty("vectors"))
    private val write = System.getenv("WRITE_VECTORS") == "1"

    private fun check(name: String, given: JsonObject, now: JsonObject) {
        if (write) File(folder, name).writeText(PRETTY.encodeToString(JsonObject.serializer(), now) + "\n") else assertEquals(given, now)
    }

    @Test
    fun sealed() {
        val file = Json.parseToJsonElement(File(folder, "sealed.json").readText()).jsonObject
        val box = Box(file.text("key"))
        // Compression may differ between versions of Java, so the zipped bytes are given.
        val zipped = Base64.getDecoder().decode(file.text("zipped"))
        val fromPhone = Base64.getEncoder().encodeToString(box.encrypt(Box.pad(zipped), ByteArray(12) { it.toByte() }))
        check("sealed.json", file, JsonObject(file + mapOf("writeToken" to JsonPrimitive(box.writeToken), "fromPhone" to JsonPrimitive(fromPhone))))
        assertEquals(file.text("text"), box.open(Base64.getDecoder().decode(fromPhone)))
        assertEquals("ä".repeat(9000), box.open(box.seal("ä".repeat(9000))))
        assertNull(Box("A".repeat(43)).open(box.seal("x")))
        assertNull(box.open(box.seal("x").also { it[0] = 1 }))
        assertNull(box.open(ByteArray(0)))
    }

    @Test
    fun types() {
        val file = Json.parseToJsonElement(File(folder, "types.json").readText()).jsonObject
        check("types.json", file, obj(
            "samples" to JsonArray(Metric.entries.map { JsonPrimitive(Sheet.typeOf(it)) }),
            "sessions" to JsonArray(SessionType.entries.map { JsonPrimitive(Sheet.typeOf(it)) }),
            "chosenSports" to JsonObject(Sport.CHOICES.associate { "${it.id}" to JsonPrimitive(it.title) }),
        ))
    }

    @Test
    fun numbers() {
        val file = Json.parseToJsonElement(File(folder, "numbers.json").readText()).jsonObject
        val sources = file["sources"]!!.jsonObject["given"]!!.jsonArray
        val sessions = file["nights"]!!.jsonObject["sessions"]!!.jsonArray
        val nights = Night.of(sessions.map { it.jsonObject }.map {
            val start = it.number("start")
            it.text("source") to Session(SessionType.SLEEP, start, it.number("end"), it.number("offset").toInt(), stages = decodeStages(it.text("stages"), start), startOffset = (it["startOffset"] ?: it["offset"])!!.jsonPrimitive.int)
        })
        val usual = file["usual"]!!.jsonObject
        fun days(all: JsonArray) = all.associate { it.jsonArray.let { (day, value) -> LocalDate.ofEpochDay(day.jsonPrimitive.long) to value.jsonPrimitive.content.toDouble() } }
        val values = days(usual["values"]!!.jsonArray)
        val today = LocalDate.ofEpochDay(usual.number("today"))
        check("numbers.json", file, buildJsonObject {
            put("sources", obj("given" to sources, "sorted" to JsonArray(sources.sortedBy { rank(it.jsonPrimitive.content) })))
            put("orders", JsonArray(file["orders"]!!.jsonArray.map { it.jsonObject }.map {
                val by = Order(mapOf("steps" to it.texts("list"))).of(Metric.STEPS)
                JsonObject(it + ("sorted" to JsonArray(it.texts("given").sortedWith(by).map(::JsonPrimitive))))
            }))
            put("heartRateSources", JsonArray(file["heartRateSources"]!!.jsonArray.map { it.jsonObject }.map {
                val readings = it["times"]!!.jsonObject.mapValues { (_, times) -> times.jsonArray.map { time -> time.jsonPrimitive.long.let { at -> Sample(Metric.HEART_RATE, at, at, 0, 100.0) } } }
                JsonObject(it + ("expected" to JsonPrimitive(it.text("recorder").let { by -> if ("others" in it) ownHeartRateSource(readings, by, it.texts("others").toSet()) else heartRateSource(readings, by) })))
            }))
            put("meant", JsonArray(file["meant"]!!.jsonArray.map { it.jsonObject }.map {
                JsonObject(it + ("expected" to JsonPrimitive(meant(it.number("end"), it["ends"]!!.jsonArray.map { end -> end.jsonPrimitive.long }))))
            }))
            put("covers", JsonArray(file["covers"]!!.jsonArray.map { it.jsonObject }.map {
                val stretches = it["stretches"]!!.jsonArray.map { it.jsonArray }.map { (from, to) -> from.jsonPrimitive.long to to.jsonPrimitive.long }
                JsonObject(it + ("expected" to JsonPrimitive(covers(stretches, it.number("start"), it.number("end")))))
            }))
            put("workouts", JsonArray(file["workouts"]!!.jsonArray.map { it.jsonObject }.map {
                val given = it["given"]!!.jsonArray.map { it.jsonArray }
                val details = given.associate { (source, start, _, details) -> (source.jsonPrimitive.content to start.jsonPrimitive.long) to details.jsonPrimitive.int }
                val found = workouts(given.map { (source, start, end) -> source.jsonPrimitive.content to Session(SessionType.ACTIVITY, start.jsonPrimitive.long, end.jsonPrimitive.long, 0) }) { source, it -> details.getValue(source to it.start) }
                JsonObject(it + ("expected" to JsonArray(found.map { group -> JsonArray(group.map { (source, it) -> JsonArray(listOf(JsonPrimitive(source), JsonPrimitive(it.start))) }) })))
            }))
            put("nights", obj("sessions" to sessions, "expected" to JsonArray(nights.values.sortedBy { it.day }.map {
                obj(
                    "day" to JsonPrimitive(it.day.toEpochDay()), "source" to JsonPrimitive(it.source), "start" to JsonPrimitive(it.start), "end" to JsonPrimitive(it.end),
                    "asleep" to JsonPrimitive(it.asleep), "deep" to JsonPrimitive(it.total(StageKind.DEEP)), "awake" to JsonPrimitive(it.total(StageKind.AWAKE)),
                    "sleep" to JsonArray(it.sleep.map { (start, end) -> JsonArray(listOf(JsonPrimitive(start), JsonPrimitive(end))) }), "offsets" to JsonArray(listOf(it.start, it.end).map { time -> JsonPrimitive(it.offsetAt(time)) }),
                )
            })))
            put("usual", JsonObject(usual + ("expected" to Usual.of(values, today)!!.let { obj("low" to num(it.low), "high" to num(it.high), "min" to num(it.min), "max" to num(it.max)) })))
            put("trends", buildJsonArray {
                for (it in file["trends"]!!.jsonArray.map { it.jsonObject }) {
                    val period = Period.valueOf(it.text("period").uppercase())
                    val trend = Trend.of(
                        it["values"]?.jsonArray?.let(::days) ?: values, period, today, it["running"]!!.jsonPrimitive.boolean, it["enough"]?.jsonPrimitive?.int ?: (period.days / 4),
                        end = it["end"]?.let { end -> LocalDate.ofEpochDay(end.jsonPrimitive.long) } ?: today,
                    )
                    add(JsonObject(it + mapOf("average" to num(trend.average), "change" to num(trend.change), "points" to JsonArray(trend.points.map { num(it.value) }), "gaps" to JsonArray(trend.gaps.map { JsonArray(listOf(it.first, it.last).map(::JsonPrimitive)) }))))
                }
            })
            put("devices", JsonArray(file["devices"]!!.jsonArray.map { it.jsonObject }.map { given ->
                val all = given["values"]!!.jsonArray.map { it.jsonArray }.associate { LocalDate.ofEpochDay(it[0].jsonPrimitive.long) to (it[1].jsonPrimitive.content.toDouble() to it[2].jsonPrimitive.content) }
                val (own, by, day) = Triple(all.mapValues { it.value.first }, all.mapValues { it.value.second }, LocalDate.ofEpochDay(given.number("today")))
                val range = Usual.of(own, day, sources = by)?.let { obj("low" to num(it.low), "high" to num(it.high), "min" to num(it.min), "max" to num(it.max)) } ?: JsonNull
                JsonObject(given + mapOf("usual" to range, "change" to num(Trend.of(own, Period.MONTH, day, sources = by).change), "months" to JsonArray(Trend.of(own, Period.ALL, day, sources = by).devices.map(::JsonPrimitive))))
            }))
            put("againstUsual", file["againstUsual"]!!.jsonObject.let { given ->
                val all = given["values"]!!.jsonArray.map { it.jsonArray }.map { (day, value, source) -> DayValue(LocalDate.ofEpochDay(day.jsonPrimitive.long), source.jsonPrimitive.content, value.jsonPrimitive.content.toDouble()) }
                JsonObject(given + ("expected" to dayValues(againstUsual(all))))
            })
            put("nightly", file["nightly"]!!.jsonObject.let { given ->
                fun values(name: String) = given[name]!!.jsonArray.map { it.jsonArray }.map { DayValue(LocalDate.ofEpochDay(it[0].jsonPrimitive.long), it[2].jsonPrimitive.content, it[1].jsonPrimitive.content.toDouble()) to (it.getOrNull(3)?.jsonPrimitive?.int ?: 0) }
                JsonObject(given + ("expected" to dayValues(nightly(values("asleep").map { it.first }, values("night"), values("whole").map { it.first }))))
            })
            put("timePerDay", file["timePerDay"]!!.jsonObject.let { given ->
                val all = given["sessions"]!!.jsonArray.map { it.jsonObject }.map { it.text("source") to Session(SessionType.MINDFULNESS, it.number("start"), it.number("end"), it.number("offset").toInt()) }
                JsonObject(given + ("expected" to dayValues(timePerDay(all))))
            })
            put("stepsPerDay", file["stepsPerDay"]!!.jsonObject.let { given ->
                val sums = StepSums()
                for (it in given["rows"]!!.jsonArray.map { it.jsonObject }) sums.add(it.text("source"), Sample(Metric.STEPS, it.number("start"), it.number("end"), it.number("offset").toInt(), it.number("value").toDouble()))
                JsonObject(given + ("expected" to dayValues(sums.days)))
            })
            put("pressure", file["pressure"]!!.jsonObject.let { given ->
                val all = given["readings"]!!.jsonArray.map { it.jsonObject }.map { BloodPressure(it.text("source"), it.number("time"), it.number("offset").toInt(), it.number("upper").toDouble(), it.number("lower").toDouble()) }
                JsonObject(given + ("expected" to JsonArray(BloodPressure.pick(all).map { JsonPrimitive(it.time) })))
            })
            put("shapes", JsonArray(file["shapes"]!!.jsonArray.map { it.jsonObject }.map { given ->
                val own = given["values"]!!.jsonObject.entries.associate { (type, rows) ->
                    Measure.entries.first { it.metric?.let(Sheet::typeOf) == type } to rows.jsonArray.map { it.jsonArray }.map { (day, value, source) -> DayValue(LocalDate.ofEpochDay(day.jsonPrimitive.long), source.jsonPrimitive.content, value.jsonPrimitive.content.toDouble()) }.associateBy { it.day }
                }
                val shape = Shape(Profile.of(given["profile"]!!.jsonObject), own)
                JsonObject(given + ("expected" to JsonObject(Measure.entries.filter { it.fromTape }.associate { it.name.lowercase() to dayValues(shape.days(it).values.toList()) })))
            }))
            put("sports", JsonObject(Sport.entries.associate { "${it.id}" to JsonArray(listOf(it.speedTitle, it.speed(3.21), it.speed(0.2), it.distance(950.4), it.distance(12345.6)).map(::JsonPrimitive)) }))
            put("details", JsonArray(file["details"]!!.jsonArray.map { it.jsonObject }.map { given ->
                val sport = given["sport"]?.jsonPrimitive?.int?.let { id -> Sport.entries.first { it.id == id } }
                val all = given["recordings"]!!.jsonArray.map { it.jsonObject }.map { own ->
                    val samples = own["samples"]!!.jsonObject.map { (type, rows) ->
                        val metric = Metric.entries.first { Sheet.typeOf(it) == type }
                        metric to rows.jsonArray.map { it.jsonArray }.map { (start, end, value) -> Sample(metric, start.jsonPrimitive.long, end.jsonPrimitive.long, 0, value.jsonPrimitive.content.toDouble()) }
                    }.toMap()
                    Workout(own.text("source"), Session(SessionType.ACTIVITY, own.number("start"), own.number("end"), 0), samples, sport)
                }
                val found = Combined(all.first(), all.drop(1))
                fun curve(metric: Metric) = JsonArray(found.readings(metric).takeIf { it.size > 1 }.orEmpty().map { num(it.value) })
                JsonObject(given + ("expected" to obj(
                    "facts" to JsonArray(found.facts.map { JsonArray(listOf(JsonPrimitive(it.name), JsonPrimitive(it.value))) }),
                    "speed" to curve(Metric.SPEED), "power" to curve(Metric.POWER),
                    "borrowed" to JsonObject(found.borrowed.mapValues { (_, details) -> JsonArray(details.map { JsonPrimitive(it.title) }) }),
                    "divided" to if (found.speedFromDistance) JsonPrimitive(found.speedTime ?: 0) else JsonNull,
                    "distanceTime" to JsonPrimitive(found.distanceTime),
                )))
            }))
            put("zones", buildJsonArray {
                for (it in file["zones"]!!.jsonArray.map { it.jsonObject }) {
                    val readings = it["readings"]!!.jsonArray.map { r -> r.jsonArray.let { (time, bpm) -> Sample(Metric.HEART_RATE, time.jsonPrimitive.long, time.jsonPrimitive.long, 0, bpm.jsonPrimitive.content.toDouble()) } }
                    val times = Zones(it.number("highest").toInt()).times(readings, it.number("end"))
                    add(JsonObject(it + mapOf(
                        "expected" to JsonArray(times.map(::JsonPrimitive)), "missing" to JsonPrimitive(Zones.missing(times, it.number("end"))),
                        "average" to num(average(readings, it.number("end"))), "runs" to JsonArray(runs(readings, 2 * MINUTE).map { run -> JsonPrimitive(run.size) }),
                    )))
                }
            })
        })
    }

    private fun dayValues(all: List<DayValue>) = JsonArray(all.sortedWith(compareBy({ it.day }, { it.source })).map { JsonArray(listOf(JsonPrimitive(it.day.toEpochDay()), num(it.value), JsonPrimitive(it.source))) })

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

    /** As JavaScript writes it, with six digits. */
    private fun num(value: Double?): JsonElement {
        val short = (value ?: return JsonNull).let { (it * 1e6).roundToLong() / 1e6 }
        return if (short == Math.rint(short)) JsonPrimitive(short.toLong()) else JsonPrimitive(short)
    }

    private fun JsonObject.text(name: String) = this[name]!!.jsonPrimitive.content
    private fun JsonObject.texts(name: String) = this[name]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.number(name: String) = this[name]!!.jsonPrimitive.long

    private companion object {
        val PRETTY = Json { prettyPrint = true; prettyPrintIndent = " " }
    }
}
