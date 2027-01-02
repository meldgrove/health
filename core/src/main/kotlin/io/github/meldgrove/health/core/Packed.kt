package io.github.meldgrove.health.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Readings of one metric in a few bytes each, in the order in which they begin, and exactly as they were. Reading a day
 * from one row is much faster than from a thousand. Each is the time since the one before, then the value, and only if
 * it is not the usual case how long it lasts and another time zone than before.
 */
fun List<Sample>.packed(): ByteArray {
    val bytes = ByteArrayOutputStream(size * 5)
    fun put(number: Long) {
        var rest = number
        while (rest and 127L.inv() != 0L) {
            bytes.write((rest and 127 or 128).toInt())
            rest = rest ushr 7
        }
        bytes.write(rest.toInt())
    }
    // Small numbers stay small, also those below 0.
    fun signed(number: Long) = put(number shl 1 xor (number shr 63))
    var time = 0L
    var offset = 0
    for (it in this) {
        // Most are whole numbers. -0.0 is none, or it would come back as 0.
        val whole = it.value.toLong().takeIf { number -> number in 0..MOST && number.toDouble().toRawBits() == it.value.toRawBits() }
        val usual = it.end == it.start && it.offset == offset
        signed(it.start - time)
        put((whole ?: 0) shl 2 or (if (usual) 0 else 1) or (if (whole != null) 0 else 2))
        if (!usual) {
            signed(it.end - it.start)
            signed(it.offset.toLong() - offset)
        }
        if (whole == null) bytes.write(ByteBuffer.allocate(8).putDouble(it.value).array())
        time = it.start
        offset = it.offset
    }
    return bytes.toByteArray()
}

private const val MOST = 1L shl 52

/** The way back from [packed]. */
fun unpacked(metric: Metric, bytes: ByteArray): List<Sample> {
    val all = ArrayList<Sample>(bytes.size / 4)
    val from = ByteBuffer.wrap(bytes)
    fun number(): Long {
        var number = 0L
        var place = 0
        while (true) {
            val byte = from.get().toLong()
            number = number or (byte and 127 shl place)
            if (byte >= 0) return number
            place += 7
        }
    }
    fun signed() = number().let { it ushr 1 xor -(it and 1) }
    var time = 0L
    var offset = 0
    while (from.hasRemaining()) {
        time += signed()
        val head = number()
        var end = time
        if (head and 1 != 0L) {
            end += signed()
            offset += signed().toInt()
        }
        all += Sample(metric, time, end, offset, if (head and 2 != 0L) from.getDouble() else (head ushr 2).toDouble())
    }
    return all
}
