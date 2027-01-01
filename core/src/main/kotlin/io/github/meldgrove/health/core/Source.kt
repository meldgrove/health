package io.github.meldgrove.health.core

/** What the person has typed into this app. The same for every build of it. */
const val TYPED = "io.github.meldgrove.health"
const val OPEN_SCALE = "com.health.openscale"
const val GADGETBRIDGE = "nodomain.freeyourgadget.gadgetbridge"

/** Files from a Zepp account; see [Zepp]. Not the app itself, which could write to Health Connect too. */
const val ZEPP = "zepp-export"

/** From the export of Apple Health, with the app or device behind it: `apple-health/Apple Watch`; see [Apple]. */
const val APPLE = "apple-health"

/** Whether it came from a file, which holds what was measured before. */
fun isImport(source: String) = appOf(source).let { it == ZEPP || it == APPLE }

/**
 * A source is an app, and the device behind it if the app names one: `app`,
 * `app/Amazfit Helio Strap`, `app/Polar H10/strap` for a chest strap, or `app//manual` for
 * what somebody typed in there. So two devices of one app are two sources.
 */
fun sourceOf(app: String, manufacturer: String?, model: String?, chestStrap: Boolean, manual: Boolean): String {
    // Both signs have a meaning in the name of a source. The ones instead look the same, so "Watch #2" is not "Watch 2".
    fun clean(text: String?) = text.orEmpty().replace('/', '∕').replace('#', '＃').trim()
    val maker = clean(manufacturer)
    val name = clean(model)
    val device = if (name.startsWith(maker, ignoreCase = true)) name else "$maker $name".trim()
    return when {
        manual -> "$app//$MANUAL"
        chestStrap -> "$app/$device/$STRAP"
        device.isEmpty() -> app
        else -> "$app/$device"
    }
}

fun appOf(source: String) = source.substringBefore('/')

private fun kind(source: String) = source.split('/').getOrNull(2)

fun isChestStrap(source: String) = kind(source) == STRAP

fun isManual(source: String) = kind(source) == MANUAL

/** "Amazfit Helio Strap, through Gadgetbridge". The app is left out [beside] a source of the same one. */
fun sourceText(source: String, beside: String? = null, appName: (String) -> String): String {
    val app = appName(appOf(source))
    if (isManual(source)) return "a manual entry in $app"
    val device = source.substringAfter('/', "").substringBefore('/').ifEmpty { if (isChestStrap(source)) "a chest strap" else return app }
    return if (beside != null && appOf(beside) == appOf(source)) device else "$device, through $app"
}

/** The same in as few words as possible, for a choice between sources. */
fun shortText(source: String, appName: (String) -> String): String =
    if (isManual(source)) "Manual entry" else source.substringAfter('/', "").substringBefore('/').ifEmpty { appName(appOf(source)) }

/** Decides between two sources as long as nothing else does, always in the same way. */
fun rank(source: String): String = when {
    source == TYPED -> "0"
    source.startsWith(OPEN_SCALE) -> "1$source"
    appOf(source) == GADGETBRIDGE -> "2$source"
    source == ZEPP -> "4"
    // A watch is worn all day, a phone often lies on the table.
    appOf(source) == APPLE -> if ("Watch" in source) "5$source" else "6$source"
    else -> "3$source"
}

/**
 * Two sources can measure the same thing. Their values are never added up: per day,
 * the first one in this order that has values wins. There is an order for each type, by
 * its name in a [Sheet]. What was typed into this app always comes first. [chosen]: the types for which the person has put a source first.
 */
class Order(val lists: Map<String, List<String>> = emptyMap(), val chosen: Set<String> = emptySet()) {
    fun of(type: String): Comparator<String> {
        val places = lists[type].orEmpty().withIndex().associate { it.value to it.index }
        return compareBy({ if (it == TYPED) -1 else places[it] ?: places.size }, ::rank)
    }

    fun of(metric: Metric) = of(Sheet.typeOf(metric))
    fun of(type: SessionType) = of(Sheet.typeOf(type))

    /** The same, but what the person has put first per type comes first. */
    fun preferring(own: Map<String, List<String>>) =
        Order((lists.keys + own.keys).associateWith { type -> (own[type].orEmpty() + lists[type].orEmpty()).distinct() }, own.filterValues { it.isNotEmpty() }.keys)

    companion object {
        /** So many days decide which source is in use now. */
        const val DAYS = 90L

        /** What several devices can measure. */
        val METRICS = listOf(
            Metric.HEART_RATE, Metric.RESTING_HEART_RATE, Metric.HRV, Metric.STEPS, Metric.RESPIRATORY_RATE, Metric.OXYGEN_SATURATION,
            Metric.SKIN_TEMPERATURE, Metric.VO2_MAX, Metric.SYSTOLIC, Metric.WEIGHT, Metric.BODY_FAT,
        )
        val SESSIONS = listOf(SessionType.SLEEP, SessionType.MINDFULNESS)

        /**
         * openScale first, because it is read directly, then the source with values on the most days.
         * An export is left out, so it comes after all others, also those without newer values: it only fills in the days before.
         */
        fun automatic(days: Map<String, Map<String, Int>>) = Order(
            days.mapValues { (_, count) -> count.keys.filterNot(::isImport).sortedWith(compareBy({ !it.startsWith(OPEN_SCALE) }, { -count.getValue(it) }, ::rank)) },
        )
    }
}

/** Only what comes from the best source. */
fun <T> List<T>.fromBest(by: Comparator<String>, source: (T) -> String): List<T> {
    val best = map(source).minWithOrNull(by) ?: return this
    return filter { source(it) == best }
}

/**
 * Whose heart rate an activity shows: a chest strap's, otherwise that with the most
 * readings, because a wristband may only measure every minute. A source has to cover at least
 * half of the minutes the best one covers. In a tie the [recorder] of the activity comes first.
 */
fun heartRateSource(readings: Map<String, List<Sample>>, recorder: String): String? {
    val minutes = readings.mapValues { (_, own) -> own.distinctBy { it.start / MINUTE }.size }
    val most = minutes.values.maxOrNull() ?: return null
    return readings.keys.filter { minutes.getValue(it) * 2 >= most }
        .minWithOrNull(compareBy({ !isChestStrap(it) }, { -readings.getValue(it).size }, { it != recorder }, ::rank))
}

/** The same for a recording shown alone: its own, or that of another device of its app, but not of one of the [others]. */
fun ownHeartRateSource(readings: Map<String, List<Sample>>, recorder: String, others: Set<String>): String? =
    if (recorder in readings) recorder else heartRateSource(readings.filterKeys { appOf(it) == appOf(recorder) && it !in others }, recorder)

/** The line below an activity: where it comes from, and what was measured by something else. */
fun originText(activity: Combined, heartRate: String?, appName: (String) -> String): String {
    val source = activity.lead.source
    val others = (listOfNotNull(heartRate?.let { it to "heart rate" }) + activity.borrowed.flatMap { (other, details) -> details.map { other to it.title } })
        .filter { it.first != source }.groupBy({ it.first }, { it.second })
    return (listOf("From ${sourceText(source, appName = appName)}.") + others.map { (other, what) ->
        "${listed(what).replaceFirstChar(Char::uppercase)} from ${sourceText(other, source, appName)}."
    }).joinToString(" ")
}

private const val STRAP = "strap"
private const val MANUAL = "manual"
