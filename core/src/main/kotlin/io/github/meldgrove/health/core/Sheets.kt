package io.github.meldgrove.health.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * All values of one type and source that begin on one UTC day: what is sent when
 * something on that day changes. The name of a type never changes.
 */
data class Sheet(val type: String, val source: String, val day: Long, val rows: List<Row>) {
    sealed interface Row
    data class Number(val start: Long, val end: Long, val offset: Int, val value: Double) : Row

    /** [startOffset]: null unless the time zone was another one at the start. */
    data class Stretch(val start: Long, val end: Long, val offset: Int, val title: String, val stages: String, val startOffset: Int? = null) : Row

    /** One line of JSON. */
    fun json(): String = buildString {
        append("{\"type\":").append(quote(type)).append(",\"source\":").append(quote(source)).append(",\"day\":").append(day).append(",\"rows\":[")
        rows.forEachIndexed { i, it ->
            if (i > 0) append(',')
            when (it) {
                is Number -> append('[').append(it.start).append(',').append(it.end).append(',').append(it.offset).append(',').append(short(it.value)).append(']')
                is Stretch -> append('[').append(it.start).append(',').append(it.end).append(',').append(it.offset).append(',').append(quote(it.title)).append(',').append(quote(it.stages)).append(it.startOffset?.let { ",$it" }.orEmpty()).append(']')
            }
        }
        append("]}")
    }

    companion object {
        fun typeOf(metric: Metric) = metric.name.lowercase()
        fun typeOf(type: SessionType) = type.name.lowercase()

        /** 62 instead of 62.0: heart rate is most of the data. */
        private fun short(value: Double) = if (value == Math.rint(value) && value < 1e9) value.toLong().toString() else value.toString()

        private fun quote(text: String) = JsonPrimitive(text).toString()
    }
}

/**
 * The content of a package. [number] grows with every package, so an old one never replaces a newer one.
 * [phone] tells the server whether this is a new phone that does not have the history. Null for one that sent before there were such numbers.
 * [highestHeartRate] and [profile] are null until the person sets them. [person]: whose openScale's measurements are, null without any.
 */
fun packageText(number: Long, phone: Long?, highestHeartRate: Int?, profile: Profile?, order: Order, person: String?, sheets: List<String>): String {
    val lists = JsonObject(order.lists.mapValues { (_, sources) -> JsonArray(sources.map(::JsonPrimitive)) })
    return "{\"version\":1,\"number\":$number,\"phone\":$phone,\"highestHeartRate\":$highestHeartRate,\"profile\":${profile?.json()},\"order\":$lists,\"chosen\":${JsonArray(order.chosen.sorted().map(::JsonPrimitive))},\"person\":${JsonPrimitive(person)},\"sheets\":[${sheets.joinToString(",")}]}"
}

/** Where the copy goes. The link that carries it: `meldgrove-health://pair?mailbox=https%3A%2F%2F…&key=…`. */
data class Mailbox(val address: String, val key: String) {
    val host: String get() = URI(address).authority

    companion object {
        const val SCHEME = "meldgrove-health"

        /** Null if [link] is anything else. Without encryption only for this device itself, for tests. */
        fun parse(link: String): Mailbox? {
            val uri = try { URI(link.trim()) } catch (_: URISyntaxException) { return null }
            if (uri.scheme != SCHEME || uri.host != "pair") return null
            val values = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val key = values["key"]?.takeIf { KEY.matches(it) } ?: return null
            val address = try { URI(URLDecoder.decode(values["mailbox"].orEmpty(), "UTF-8")) } catch (_: URISyntaxException) { return null } catch (_: IllegalArgumentException) { return null }
            if (address.host == null || address.userInfo != null) return null
            if (address.scheme != "https" && !(address.scheme == "http" && address.host == "localhost")) return null
            return Mailbox("${address.scheme}://${address.authority}", key)
        }

        /**
         * The link somewhere in [text]. A terminal breaks the long link into lines when it
         * is copied, so spaces and line breaks don't count.
         */
        fun find(text: String): Mailbox? = LINK.find(text.filterNot { it.isWhitespace() })?.let { parse(it.value) }

        private val LINK = Regex("$SCHEME://pair\\?mailbox=[^&]+&key=[A-Za-z0-9_-]{43}")

        // 32 bytes: 42 full characters and one that holds the last four bits.
        private val KEY = Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]")
    }
}
