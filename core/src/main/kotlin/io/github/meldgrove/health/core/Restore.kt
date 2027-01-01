package io.github.meldgrove.health.core

import java.nio.ByteBuffer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Why a file could not be read, in words for the person. */
open class FileProblem(message: String) : Exception(message)

/**
 * What the person's server has, as the file its command `restore` writes: packages like those
 * the phone sends, each after its length. docs/sync.md, "The way back".
 * [phone]: under this number the server lets a phone replace everything, because it has read this file.
 * [first]: the source that the person has put first, for each type where they did. [person]: whose openScale's measurements are.
 */
class Restore private constructor(
    private val box: Box, private val parts: List<ByteArray>, val phone: Long, val highestHeartRate: Int?, val profile: Profile?, val first: Map<String, String>, val person: String?,
) {
    /** One part after the other, because all of them together can be large. */
    fun read(onSheets: (List<Sheet>) -> Unit) = parts.forEachIndexed { i, part ->
        val content = content(box, part)
        if (content.number("part") != i + 1L || content.number("phone") != phone) throw FileProblem(DAMAGED)
        onSheets(content["sheets"]!!.jsonArray.map { sheet(it.jsonObject) })
    }

    companion object {
        private const val DAMAGED = "This file is damaged or not complete. Make a new one on your server."
        private const val UNKNOWN = "This is not a file that your server made with \"restore\"."

        fun open(file: ByteArray, key: String): Restore {
            val box = Box(key)
            val parts = split(file)
            val first = content(box, parts.first())
            if (first.number("parts") != parts.size.toLong()) throw FileProblem(DAMAGED)
            val order = first["order"] as? JsonObject
            val chosen = (first["chosen"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
            return Restore(
                box, parts, first.number("phone"), first["highestHeartRate"]?.jsonPrimitive?.intOrNull, (first["profile"] as? JsonObject)?.let(Profile::of),
                chosen.mapNotNull { type -> (order?.get(type) as? JsonArray)?.firstOrNull()?.let { type to it.jsonPrimitive.content } }.toMap(), first["person"]?.jsonPrimitive?.contentOrNull,
            )
        }

        private fun split(file: ByteArray): List<ByteArray> {
            val rest = ByteBuffer.wrap(file)
            val parts = mutableListOf<ByteArray>()
            while (rest.remaining() >= 4) {
                val length = rest.getInt()
                // Each part begins with the number of its format.
                if (length <= 0 || rest.hasRemaining() && rest.get(rest.position()) != Box.FORMAT.toByte()) throw FileProblem(UNKNOWN)
                if (length > rest.remaining()) throw FileProblem(DAMAGED)
                parts += ByteArray(length).also(rest::get)
            }
            if (parts.isEmpty()) throw FileProblem(UNKNOWN)
            if (rest.hasRemaining()) throw FileProblem(DAMAGED)
            return parts
        }

        private fun content(box: Box, part: ByteArray): JsonObject {
            val text = box.open(part) ?: throw FileProblem("This file is damaged, or from another server than the one this phone is connected to.")
            return try { Json.parseToJsonElement(text).jsonObject } catch (_: SerializationException) { throw FileProblem(DAMAGED) }
        }

        private fun JsonObject.number(name: String): Long = this[name]?.jsonPrimitive?.long ?: throw FileProblem(UNKNOWN)

        private fun sheet(it: JsonObject): Sheet {
            val type = it["type"]!!.jsonPrimitive.content
            val rows = it["rows"]!!.jsonArray.map { row -> row as JsonArray }.map { row ->
                val (start, end) = row.map { it.jsonPrimitive }
                val offset = row[2].jsonPrimitive.int
                if (row.size == 4) Sheet.Number(start.long, end.long, offset, row[3].jsonPrimitive.double)
                else Sheet.Stretch(start.long, end.long, offset, row[3].jsonPrimitive.content, row[4].jsonPrimitive.content, row.getOrNull(5)?.jsonPrimitive?.int)
            }
            return Sheet(type, it["source"]!!.jsonPrimitive.content, it.number("day"), rows)
        }
    }
}
