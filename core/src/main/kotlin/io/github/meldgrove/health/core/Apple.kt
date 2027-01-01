package io.github.meldgrove.health.core

import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream

/**
 * Reads the export of Apple Health: a ZIP with one XML file of up to some GB, so it is read as a stream and never
 * as a whole. What is taken from it and how: docs/apple-health.md. [zone] is where the person lived, because
 * the export gives all times in the time zone it was made in. [onRead] gets the number of entries read so far.
 */
class Apple(private val file: InputStream, private val zone: ZoneId, private val onRead: (Int) -> Unit = {}) {
    /** When the export was made. A newer one replaces what an older one said about the same day. */
    private var made = 0L
    private var read = 0
    private val sources = HashMap<String, String>()

    /** Values by type, source and day, until all of a type are there: the export is not in the order of time. */
    private val days = LinkedHashMap<Pair<Metric, String>, HashMap<Long, Values>>()
    private var type = ""

    /** So often a type has begun. Each has one block, but nobody promises that. */
    private val blocks = HashMap<String, Int>()
    private val sleep = LinkedHashMap<String, MutableList<Asleep>>()

    private val workouts = mutableListOf<Entry.Workout>()

    /** Hands over records until the file ends. The same file always gives the same ids. Throws a [FileProblem]. */
    fun read(onRecord: (Record) -> Unit) {
        val zip = reading { ZipInputStream(file.buffered(BUFFER)) }
        while (true) {
            val entry = reading { zip.nextEntry } ?: throw FileProblem(UNKNOWN)
            // The name depends on the language of the phone. The other XML file has the medical format CDA.
            if (!entry.name.endsWith(".xml", ignoreCase = true) || entry.name.endsWith("_cda.xml", ignoreCase = true)) continue
            val tags = Tags(zip)
            if (!generateSequence { reading(tags::next) }.take(FIRST).any { tags.name == "HealthData" }) continue
            read(tags, onRecord)
            return
        }
    }

    private fun read(tags: Tags, onRecord: (Record) -> Unit) {
        // What is between the beginning and the end of a record or a workout belongs to it.
        var open: Entry? = null
        var complete = false
        while (reading(tags::next) != null) {
            when (tags.name) {
                "ExportDate" -> made = tags["value"]?.let { reading { timeOf(it) } } ?: 0
                "Record" -> {
                    val type = reading { tags["type"] }.orEmpty()
                    if (type != this.type) {
                        flush(onRecord)
                        this.type = type
                        blocks.merge(type, 1, Int::plus)
                    }
                    open = reading { entry(tags) }?.takeIf { one -> if (tags.closed) reading { add(one) }; !tags.closed }
                }
                "Workout" -> open = reading { workout(tags) }?.also { if (tags.closed) workouts += it }?.takeIf { !tags.closed }
                "MetadataEntry" -> open?.let { entry -> tags["key"]?.let { entry.facts[it] = tags["value"].orEmpty() } }
                "WorkoutStatistics" -> (open as? Entry.Workout)?.let { reading { it.add(tags["type"].orEmpty(), tags["sum"], tags["unit"]) } }
                "/Record" -> { (open as? Entry.One)?.let { reading { add(it) } }; open = null }
                "/Workout" -> { (open as? Entry.Workout)?.let(workouts::add); open = null }
                "/HealthData" -> complete = true
            }
        }
        if (!complete) throw FileProblem(DAMAGED)
        flush(onRecord)
        reading { activities() }.forEach(onRecord)
        for ((source, all) in sleep) for (it in nights(all)) onRecord(Record(source, "SLEEP $source ${it.start}", sessions = listOf(it), version = made))
        onRead(read)
    }

    /** Whatever does not look like an export ends here, but no trouble of the one who takes the records. */
    private fun <T> reading(work: () -> T): T = try {
        work()
    } catch (e: FileProblem) {
        throw e
    } catch (_: RuntimeException) {
        throw FileProblem(DAMAGED)
    } catch (_: IOException) {
        throw FileProblem(DAMAGED)
    }

    private sealed class Entry(val source: String, val start: Long, val end: Long) {
        val facts = HashMap<String, String>()

        class One(val type: String, source: String, start: Long, end: Long, val value: String) : Entry(source, start, end) {
            var unit = ""
        }

        class Workout(val kind: String, source: String, start: Long, end: Long, val length: Long) : Entry(source, start, end) {
            var meters = 0.0
            var calories = 0.0

            fun add(type: String, sum: String?, unit: String?) {
                val value = sum?.toDoubleOrNull() ?: return
                // Only one kind of distance counts, or a total and its parts would be added up.
                if (type.startsWith("${QUANTITY}Distance")) meters = maxOf(meters, (METERS[unit] ?: return) * value)
                if (type == "${QUANTITY}ActiveEnergyBurned") calories = maxOf(calories, (CALORIES[unit] ?: return) * value)
            }
        }
    }

    private class Asleep(val kind: StageKind, val start: Long, val end: Long, val zone: ZoneId)

    /** Null if the app has no place for it. */
    private fun entry(tags: Tags): Entry.One? {
        if (++read % SAY == 0) onRead(read)
        if (type !in TYPES && type != SLEEP && type != MINDFUL) return null
        val value = tags["value"].orEmpty()
        if (type == SLEEP && value !in STAGES) return null
        return Entry.One(type, source(tags), timeOf(tags["startDate"]!!), timeOf(tags["endDate"]!!), value).apply { unit = tags["unit"].orEmpty() }
    }

    private fun source(tags: Tags): String = tags["sourceName"].orEmpty().let { name -> sources.getOrPut(name) { sourceOf(APPLE, null, name.replace('\u00a0', ' '), false, false) } }

    /** What somebody typed in never looks measured. */
    private val Entry.from get() = if (facts["HKWasUserEntered"] == "1") sourceOf(APPLE, null, null, false, true) else source

    private val Entry.zone get() = try { facts["HKTimeZone"]?.let(ZoneId::of) } catch (_: DateTimeException) { null } ?: this@Apple.zone

    private fun add(one: Entry.One) {
        when (one.type) {
            SLEEP -> if (one.end > one.start) sleep.getOrPut(one.from, ::mutableListOf) += Asleep(STAGES.getValue(one.value), one.start, one.end, one.zone)
            MINDFUL -> if (one.end > one.start) calm += Record(
                one.from, "MINDFULNESS ${one.from} ${one.start}", sessions = listOf(Session(SessionType.MINDFULNESS, one.start, one.end, offset(one.start, one.zone))), version = made,
            )
            else -> {
                val (metric, units) = TYPES.getValue(one.type)
                val value = (one.value.toDoubleOrNull() ?: return) * (units[one.unit] ?: return) + if (one.unit == "degF") FAHRENHEIT else 0.0
                if (value <= 0) return
                // The average of a whole night can begin a little before the sleep, and then nobody would find it there.
                val start = if (metric == Metric.SKIN_TEMPERATURE) (one.start + one.end) / 2 else one.start
                days.getOrPut(metric to one.from, ::HashMap).getOrPut(start.floorDiv(DAY), ::Values).add(start, if (metric == Metric.STEPS) one.end else start, value)
            }
        }
    }

    /**
     * Some apps have kept the start of an earlier workout for the next ones, which then seem to last for days.
     * How long each was is right, so it begins that long before its end. A shorter break is a pause.
     * Of two that still have the same start the longer one counts: it is the same workout, written twice.
     */
    private fun activities(): List<Record> = workouts.groupBy { it.from to it.start }.values.flatMap { own ->
        own.distinctBy { it.end }.sortedBy { it.end }.mapIndexed { i, it ->
            val rest = it.end - it.start - it.length
            it to if (it.length > 0 && rest > if (i > 0) 1000 else 3 * HOUR) it.end - it.length else it.start
        }
    }.sortedByDescending { (it, start) -> it.end - start }.distinctBy { (it, start) -> it.from to start }.map { (it, start) -> record(it, start) }

    private val calm = mutableListOf<Record>()

    private fun offset(time: Long, zone: ZoneId = this.zone) = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds

    /** Hands over all of the type that has just ended. */
    private fun flush(onRecord: (Record) -> Unit) {
        val block = blocks[type]?.takeIf { it > 1 }?.let { " $it" }.orEmpty()
        for ((key, own) in days) for ((day, values) in own.toSortedMap()) {
            val (metric, source) = key
            val samples = values.sorted().map { (start, end, value) -> Sample(metric, start, end, offset(start), value) }
            // A measurement of the body can be deleted alone.
            if (metric in SINGLE) for (it in samples) onRecord(Record(source, "${metric.name} $source ${it.start}", listOf(it), version = made))
            else onRecord(Record(source, "${metric.name}$block $source $day", samples, version = made))
        }
        days.clear()
        calm.forEach(onRecord)
        calm.clear()
    }

    private fun workout(tags: Tags): Entry.Workout? {
        if (++read % SAY == 0) onRead(read)
        val length = (tags["duration"]?.toDoubleOrNull() ?: 0.0) * (LENGTHS[tags["durationUnit"]] ?: 0L)
        val it = Entry.Workout(
            tags["workoutActivityType"].orEmpty().removePrefix("HKWorkoutActivityType"), source(tags), timeOf(tags["startDate"]!!), timeOf(tags["endDate"]!!),
            Math.round(length / 1000) * 1000,
        )
        // Until iOS 15 the sums stood here.
        it.add("${QUANTITY}Distance", tags["totalDistance"], tags["totalDistanceUnit"])
        it.add("${QUANTITY}ActiveEnergyBurned", tags["totalEnergyBurned"], tags["totalEnergyBurnedUnit"])
        return it.takeIf { it.end > it.start }
    }

    private fun record(it: Entry.Workout, start: Long): Record {
        val inside = it.facts["HKIndoorWorkout"] == "1"
        val sport = when (it.kind) {
            "Cycling" -> if (inside) Sport.INDOOR_CYCLING else Sport.CYCLING
            "Running" -> if (inside) Sport.TREADMILL else Sport.RUNNING
            "Rowing" -> if (inside) Sport.ROWING_MACHINE else Sport.ROWING
            "Swimming" -> when (it.facts["HKSwimmingLocationType"]) { "1" -> Sport.POOL_SWIMMING; "2" -> Sport.OPEN_WATER_SWIMMING; else -> Sport.SWIMMING }
            else -> SPORTS[it.kind] ?: Sport.OTHER
        }
        // "CoreTraining" has no type here, but its name says what it was.
        val title = if (sport != Sport.OTHER || it.kind.isEmpty() || it.kind == "Other") sport.title else it.kind.replace(WORDS, " $1").trim().lowercase().replaceFirstChar(Char::uppercase)
        // "1234 cm"
        val climbed = it.facts["HKElevationAscended"]?.split(' ')?.let { (number, unit) -> number.toDoubleOrNull()?.times(METERS[unit] ?: 0.0) } ?: 0.0
        val offset = offset(start, it.zone)
        val samples = listOf(Metric.SPORT to sport.id.toDouble(), Metric.DISTANCE to it.meters, Metric.ACTIVE_CALORIES to it.calories, Metric.ELEVATION_GAINED to climbed)
            .filter { (metric, value) -> value > 0 || metric == Metric.SPORT }.map { (metric, value) -> Sample(metric, start, it.end, offset, value) }
        return Record(it.from, "ACTIVITY ${it.from} $start", samples, listOf(Session(SessionType.ACTIVITY, start, it.end, offset, title)), made)
    }

    /** Stretches of sleep without a gap are one session: between two of them nobody was seen asleep. A second is rounding. */
    private fun nights(all: List<Asleep>): List<Session> {
        val groups = mutableListOf<MutableList<Asleep>>()
        var until = 0L
        for (it in all.sortedWith(compareBy({ it.start }, { -it.end }))) {
            if (groups.isEmpty() || it.start - until > 1000) groups += mutableListOf(it) else groups.last() += it
            until = maxOf(until, it.end)
        }
        return groups.map { own ->
            val end = own.maxBy { it.end }
            Session(SessionType.SLEEP, own.first().start, end.end, offset(end.end, end.zone), stages = stages(own), startOffset = offset(own.first().start, own.first().zone))
        }
    }

    /** Some apps write the whole night and its parts. Where they overlap, what says more counts. */
    private fun stages(own: List<Asleep>): List<Stage> {
        val times = own.flatMap { listOf(it.start, it.end) }.distinct().sorted()
        val all = mutableListOf<Stage>()
        times.zipWithNext { from, to ->
            val kind = own.filter { it.start < to && it.end > from }.minByOrNull { PRECISE.indexOf(it.kind) }?.kind ?: return@zipWithNext
            val last = all.lastOrNull()
            if (last?.kind == kind && last.end == from) all[all.lastIndex] = last.copy(end = to) else all += Stage(kind, from, to)
        }
        return all
    }

    /** The values of one day without an object for each: there can be millions until a type ends. */
    private class Values {
        private var times = LongArray(8)
        private var numbers = DoubleArray(4)
        private var size = 0

        fun add(start: Long, end: Long, value: Double) {
            if (size == numbers.size) {
                times = times.copyOf(times.size * 2)
                numbers = numbers.copyOf(size * 2)
            }
            times[size * 2] = start
            times[size * 2 + 1] = end
            numbers[size++] = value
        }

        /** In the order of time. Of two that begin at the same time the longer one, which holds the other. */
        fun sorted(): List<Triple<Long, Long, Double>> = (0 until size).map { Triple(times[it * 2], times[it * 2 + 1], numbers[it]) }
            .sortedWith(compareBy({ it.first }, { -it.second }, { -it.third })).distinctBy { it.first }
    }

    /** One tag after the other. No XML parser of Java: Apple's description of the format at the top of the file is at times faulty, and they refuse it. */
    private class Tags(private val input: InputStream) {
        private val block = ByteArray(BUFFER)
        private var at = 0
        private var end = 0
        private var tag = ByteArray(4096)
        private var size = 0

        /** "Record", or "/Record" for the end of one. */
        var name = ""
            private set

        /** Whether nothing stands inside of it. */
        val closed get() = tag[size - 1] == '/'.code.toByte()

        private fun byte(): Int {
            if (at == end) {
                end = input.read(block)
                at = 0
                if (end <= 0) { end = 0; return -1 }
            }
            return block[at++].toInt()
        }

        /** Null at the end of the file. */
        fun next(): Tags? {
            do { val it = byte(); if (it == -1 && end == 0) return null } while (it != '<'.code)
            size = 0
            var quoted = 0
            while (true) {
                val it = byte()
                if (it == -1 && end == 0) throw IOException()
                // In the description at the top, a quote can be an apostrophe.
                if (it == quoted) quoted = 0 else if (quoted == 0 && tag[0] != '!'.code.toByte() && (it == '"'.code || it == '\''.code)) quoted = it
                if (it == '>'.code && quoted == 0) break
                if (size == MOST) throw IOException()
                if (size == tag.size) tag = tag.copyOf(size * 2)
                tag[size++] = it.toByte()
            }
            if (size == 0) throw IOException()
            name = NAMES.find { size >= it.length && begins(it) && (size == it.length || tag[it.length] in 0..' '.code || tag[it.length] == '/'.code.toByte()) }.orEmpty()
            return this
        }

        private fun begins(name: String): Boolean {
            for (i in name.indices) if (tag[i] != name[i].code.toByte()) return false
            return true
        }

        /** The value of an attribute. */
        operator fun get(key: String): String? {
            var i = 0
            while (i < size) {
                while (i < size && tag[i] != '='.code.toByte()) i++
                val quote = i + 1
                if (quote >= size) return null
                var close = quote + 1
                while (close < size && tag[close] != tag[quote]) close++
                val from = i - key.length
                if (from > 0 && tag[from - 1] in 0..' '.code && key.indices.all { tag[from + it] == key[it].code.toByte() }) return plain(String(tag, quote + 1, close - quote - 1))
                i = close + 1
            }
            return null
        }

        private fun plain(text: String) = if ('&' !in text) text else SIGN.replace(text) { found ->
            val sign = found.groupValues[1]
            when {
                sign.startsWith("#x") -> String(Character.toChars(sign.drop(2).toInt(16)))
                sign.startsWith("#") -> String(Character.toChars(sign.drop(1).toInt()))
                else -> SIGNS[sign] ?: found.value
            }
        }
    }

    private companion object {
        const val DAMAGED = "This file is damaged or not complete."
        const val UNKNOWN = "This is not an Apple Health export."
        const val BUFFER = 1 shl 16
        const val DAY = 24 * HOUR

        /** Among so many tags at the top, the description included, the data has begun. */
        const val FIRST = 1000

        /** A longer tag is none. */
        const val MOST = 1 shl 20
        const val SAY = 50_000
        const val QUANTITY = "HKQuantityTypeIdentifier"
        const val SLEEP = "HKCategoryTypeIdentifierSleepAnalysis"
        const val MINDFUL = "HKCategoryTypeIdentifierMindfulSession"
        const val FAHRENHEIT = -32 / 1.8
        val NAMES = listOf("Record", "/Record", "MetadataEntry", "Workout", "/Workout", "WorkoutStatistics", "ExportDate", "HealthData", "/HealthData")
        val SIGN = Regex("&(#?\\w+);")
        val SIGNS = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")
        val WORDS = Regex("(?<=[a-z])([A-Z])")
        val SINGLE = setOf(Metric.WEIGHT, Metric.BODY_FAT, Metric.SYSTOLIC, Metric.DIASTOLIC)

        val METERS = mapOf("m" to 1.0, "km" to 1000.0, "cm" to .01, "mi" to 1609.344, "yd" to .9144, "ft" to .3048, "in" to .0254)
        val LENGTHS = mapOf("min" to MINUTE, "s" to 1000L, "hr" to HOUR)
        val CALORIES = mapOf("kcal" to 1.0, "Cal" to 1.0, "kJ" to 1 / 4.184)
        private val RATE = mapOf("count/min" to 1.0)
        private val SHARE = mapOf("%" to 100.0)
        private val MMHG = mapOf("mmHg" to 1.0)

        /** What the app has a place for, with its units. */
        val TYPES = mapOf(
            "HeartRate" to (Metric.HEART_RATE to RATE),
            "RestingHeartRate" to (Metric.RESTING_HEART_RATE to RATE),
            "HeartRateVariabilitySDNN" to (Metric.HRV_SDNN to mapOf("ms" to 1.0)),
            "RespiratoryRate" to (Metric.RESPIRATORY_RATE to RATE),
            "OxygenSaturation" to (Metric.OXYGEN_SATURATION to SHARE),
            "AppleSleepingWristTemperature" to (Metric.SKIN_TEMPERATURE to mapOf("degC" to 1.0, "degF" to 1 / 1.8)),
            "VO2Max" to (Metric.VO2_MAX to mapOf("mL/min·kg" to 1.0)),
            "StepCount" to (Metric.STEPS to mapOf("count" to 1.0)),
            "BodyMass" to (Metric.WEIGHT to mapOf("kg" to 1.0, "g" to .001, "lb" to .45359237, "st" to 6.35029318)),
            "BodyFatPercentage" to (Metric.BODY_FAT to SHARE),
            "BloodPressureSystolic" to (Metric.SYSTOLIC to MMHG),
            "BloodPressureDiastolic" to (Metric.DIASTOLIC to MMHG),
        ).mapKeys { QUANTITY + it.key }

        /** Without "InBed": an iPhone that only knows when somebody was in bed has not measured sleep. */
        val STAGES = mapOf(
            "Asleep" to StageKind.ASLEEP, "AsleepUnspecified" to StageKind.ASLEEP, "AsleepCore" to StageKind.LIGHT, "AsleepDeep" to StageKind.DEEP,
            "AsleepREM" to StageKind.REM, "Awake" to StageKind.AWAKE,
        ).mapKeys { "HKCategoryValueSleepAnalysis" + it.key }

        /** What says most comes first. */
        val PRECISE = listOf(StageKind.AWAKE, StageKind.DEEP, StageKind.REM, StageKind.LIGHT, StageKind.ASLEEP)

        /** By Apple's name. Those that depend on more than the name are in [record]. */
        val SPORTS = mapOf(
            "TraditionalStrengthTraining" to Sport.STRENGTH, "FunctionalStrengthTraining" to Sport.FUNCTIONAL_TRAINING, "Walking" to Sport.WALKING, "Hiking" to Sport.HIKING,
            "Yoga" to Sport.YOGA, "HighIntensityIntervalTraining" to Sport.INTERVAL_TRAINING, "Elliptical" to Sport.ELLIPTICAL, "StairClimbing" to Sport.STAIR_MACHINE,
            "Stairs" to Sport.STAIR_CLIMBING, "Flexibility" to Sport.STRETCHING, "Gymnastics" to Sport.GYMNASTICS, "Pilates" to Sport.PILATES, "Dance" to Sport.DANCING,
            "CardioDance" to Sport.DANCING, "SocialDance" to Sport.DANCING, "WheelchairWalkPace" to Sport.WHEELCHAIR, "WheelchairRunPace" to Sport.WHEELCHAIR,
            "Soccer" to Sport.SOCCER, "Basketball" to Sport.BASKETBALL, "Volleyball" to Sport.VOLLEYBALL, "Handball" to Sport.HANDBALL, "Rugby" to Sport.RUGBY,
            "AmericanFootball" to Sport.AMERICAN_FOOTBALL, "AustralianFootball" to Sport.AUSTRALIAN_FOOTBALL, "Baseball" to Sport.BASEBALL, "Softball" to Sport.SOFTBALL,
            "Cricket" to Sport.CRICKET, "WaterPolo" to Sport.WATER_POLO, "DiscSports" to Sport.FRISBEE, "Tennis" to Sport.TENNIS, "TableTennis" to Sport.TABLE_TENNIS,
            "Badminton" to Sport.BADMINTON, "Squash" to Sport.SQUASH, "Racquetball" to Sport.RACQUETBALL, "Boxing" to Sport.BOXING, "MartialArts" to Sport.MARTIAL_ARTS,
            "Fencing" to Sport.FENCING, "PaddleSports" to Sport.PADDLING, "Sailing" to Sport.SAILING, "SurfingSports" to Sport.SURFING, "UnderwaterDiving" to Sport.SCUBA_DIVING,
            "DownhillSkiing" to Sport.SKIING, "CrossCountrySkiing" to Sport.SKIING, "Snowboarding" to Sport.SNOWBOARDING, "SkatingSports" to Sport.SKATING,
            "Climbing" to Sport.ROCK_CLIMBING, "Golf" to Sport.GOLF,
        )

        /** "2026-05-31 17:10:00 +0200". Read by hand, because there are millions of them. */
        fun timeOf(text: String): Long {
            fun number(at: Int, length: Int): Int {
                var it = 0
                for (i in at until at + length) it = it * 10 + (text[i] - '0').also { digit -> require(digit in 0..9) }
                return it
            }
            val day = LocalDate.of(number(0, 4), number(5, 2), number(8, 2)).toEpochDay()
            val offset = (number(21, 2) * 60 + number(23, 2)) * if (text[20] == '-') -1 else 1
            return day * DAY + number(11, 2) * HOUR + (number(14, 2) - offset) * MINUTE + number(17, 2) * 1000L
        }
    }
}
