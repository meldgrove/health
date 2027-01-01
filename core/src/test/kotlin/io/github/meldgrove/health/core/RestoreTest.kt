package io.github.meldgrove.health.core

import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** With a file the server wrote: `WRITE_VECTORS=1 npm test` in server/. */
class RestoreTest {
    private val given = Json.parseToJsonElement(File(System.getProperty("vectors"), "restore.json").readText()).jsonObject
    private val key = given["key"]!!.jsonPrimitive.content
    private val file = Base64.getDecoder().decode(given["file"]!!.jsonPrimitive.content)

    private fun read(file: ByteArray, key: String = this.key) = buildList { Restore.open(file, key).read { addAll(it) } }
    private fun problem(file: ByteArray, key: String = this.key) = assertThrows(FileProblem::class.java) { read(file, key) }.message!!

    @Test
    fun `reads what the server wrote`() {
        assertEquals(given["sheets"]!!.jsonArray.map { it.jsonPrimitive.content }, read(file).map { it.json() })
        assertEquals(given["phone"]!!.jsonPrimitive.long, Restore.open(file, key).phone)
        assertEquals(185, Restore.open(file, key).highestHeartRate)
        assertEquals("only where the person chose", mapOf("sleep" to "b"), Restore.open(file, key).first)
        assertEquals("1 Ada B", Restore.open(file, key).person)
        assertEquals(Profile(LocalDate.of(1988, 4, 12), Sex.FEMALE, 170.5), Restore.open(file, key).profile)
    }

    @Test
    fun `says why a file can't be read`() {
        val first = 4 + ByteBuffer.wrap(file).getInt()
        val parts = listOf(file.copyOf(first), file.copyOfRange(first, file.size))
        for (bad in listOf(parts[0], file.copyOf(file.size - 1), file + 0, parts[1] + parts[0], parts[0] + parts[0], parts[1])) assertEquals(true, "damaged" in problem(bad))
        assertEquals(true, "another server" in problem(file, "A".repeat(43)))
        assertEquals(true, "another server" in problem(file.copyOf().also { it[40] = (it[40] + 1).toByte() }))
        for (other in listOf(ByteArray(0), ByteArray(3), "{\"a\": 1, \"b\": 2}".toByteArray(), "PK\u0003\u0004".toByteArray() + ByteArray(50))) assertEquals(true, "not a file" in problem(other))
    }
}
