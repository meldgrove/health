package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetsTest {
    private val key = "k".repeat(42) + "8"

    @Test
    fun `a sheet is one line of JSON`() {
        assertEquals(
            """{"type":"weight","source":"a","day":3,"rows":[[1,2,3600,75.5],[3,3,0,62]]}""",
            Sheet("weight", "a", 3, listOf(Sheet.Number(1, 2, 3600, 75.5), Sheet.Number(3, 3, 0, 62.0))).json(),
        )
        assertEquals(
            """{"type":"activity","source":"a","day":0,"rows":[[1,2,0,"Row \"A\"\n","L0-60"]]}""",
            Sheet("activity", "a", 0, listOf(Sheet.Stretch(1, 2, 0, "Row \"A\"\n", "L0-60"))).json(),
        )
    }

    @Test
    fun `reads the link of a mailbox`() {
        assertEquals(Mailbox("https://box.example.workers.dev", key), Mailbox.parse(" meldgrove-health://pair?mailbox=https%3A%2F%2Fbox.example.workers.dev&key=$key\n"))
        assertEquals("localhost:8787", Mailbox.parse("meldgrove-health://pair?mailbox=http%3A%2F%2Flocalhost%3A8787&key=$key")?.host)
    }

    @Test
    fun `finds the link in copied text, also broken into lines`() {
        val link = "meldgrove-health://pair?mailbox=https%3A%2F%2Fbox.example.workers.dev&key=$key"
        val mailbox = Mailbox("https://box.example.workers.dev", key)
        for (text in listOf(link, " $link\n", link.chunked(40).joinToString("  \r\n"), "▀▄█\n\n$link\n\nWhoever has this can read your health data.")) assertEquals(text, mailbox, Mailbox.find(text))
        for (text in listOf("", "hello world", link.dropLast(1), link.replace("https", "http"))) assertNull(text, Mailbox.find(text))
    }

    @Test
    fun `refuses other links, short keys and addresses without encryption`() {
        for (link in listOf(
            "", "hello world", "https://pair?mailbox=https%3A%2F%2Fa.example&key=$key", "meldgrove-health://other?mailbox=https%3A%2F%2Fa.example&key=$key",
            "meldgrove-health://pair?mailbox=http%3A%2F%2Fa.example&key=$key", "meldgrove-health://pair?mailbox=https%3A%2F%2Fa.example&key=short",
            "meldgrove-health://pair?key=$key", "meldgrove-health://pair?mailbox=https%3A%2F%2Fgood.example%40bad.example&key=$key", "meldgrove-health://pair?mailbox=%zz&key=$key",
        )) assertNull(link, Mailbox.parse(link))
    }
}
