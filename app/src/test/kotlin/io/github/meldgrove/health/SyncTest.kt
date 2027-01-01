package io.github.meldgrove.health

import android.Manifest
import android.app.Application
import android.app.job.JobScheduler
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.github.meldgrove.health.core.Box
import io.github.meldgrove.health.core.GADGETBRIDGE
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(context, null)
    private val sync = Sync(context, store)
    private var onRequest = {}
    private val packages = mutableListOf<ByteArray>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api/") { call ->
            val body = call.requestBody.readBytes()
            onRequest()
            if (body.isNotEmpty()) packages += body
            val answer = """{"fetched":null}""".toByteArray()
            call.sendResponseHeaders(200, answer.size.toLong())
            call.responseBody.use { it.write(answer) }
        }
        start()
    }
    private val key = "A".repeat(43)

    @After
    fun close() {
        server.stop(0)
        store.close()
    }

    @Test
    fun `the hourly job comes back after Android has dropped it`() {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        sync.restoreJob()
        assertEquals(0, scheduler.allPendingJobs.size)

        sync.turnOn(Mailbox("http://127.0.0.1:${server.address.port}", key))
        scheduler.cancelAll()
        sync.restoreJob()
        assertEquals(1, scheduler.allPendingJobs.size)

        sync.turnOff()
        sync.restoreJob()
        assertEquals(0, scheduler.allPendingJobs.size)
    }

    @Test
    fun `an update with another format sends everything once more`() {
        shadowOf(context).grantPermissions(Manifest.permission.INTERNET)
        store.put(listOf(Record(GADGETBRIDGE, "a", listOf(Sample(Metric.HEART_RATE, 0, 0, 0, 60.0)))))
        sync.turnOn(Mailbox("http://127.0.0.1:${server.address.port}", key))
        repeat(2) { sync.send(190, null, Order()) {} }
        assertNull(sync.state!!.error)
        assertEquals(1, packages.size)

        // As the version before formats left it.
        context.getSharedPreferences("sync", Context.MODE_PRIVATE).edit(commit = true) { remove("format") }
        repeat(2) { sync.send(190, null, Order()) {} }
        assertEquals(2, packages.size)
        assertTrue("60" in Box(key).open(packages.last())!!)

        // The server may have missed that a value was deleted.
        store.put(listOf(Record(GADGETBRIDGE, "a", emptyList())))
        sync.send(190, null, Order()) {}
        context.getSharedPreferences("sync", Context.MODE_PRIVATE).edit(commit = true) { remove("format") }
        sync.send(190, null, Order()) {}
        assertEquals(4, packages.size)
        assertTrue("\"rows\":[]" in Box(key).open(packages.last())!!)
    }

    private fun turnOn() {
        shadowOf(context).grantPermissions(Manifest.permission.INTERNET)
        store.put(listOf(Record("a", "1", listOf(Sample(Metric.WEIGHT, 0, 0, 0, 75.0)))))
        sync.turnOn(Mailbox("http://127.0.0.1:${server.address.port}", key))
    }

    @Test
    fun `a new order is sent even if no day has changed`() {
        turnOn()
        fun send(vararg sources: String): Int {
            sync.send(190, null, Order(mapOf("weight" to sources.toList()))) {}
            assertNull(sync.state!!.error)
            return packages.size
        }
        assertEquals(1, send("a", "b"))
        assertEquals("nothing new", 1, send("a", "b"))
        assertEquals(2, send("b", "a"))
        assertTrue(Box(key).open(packages.last())!!.endsWith("\"highestHeartRate\":190,\"profile\":null,\"order\":{\"weight\":[\"b\",\"a\"]},\"chosen\":[],\"person\":null,\"sheets\":[]}"))
        assertEquals("nothing new", 2, send("b", "a"))
        store.setPerson(Person(1, "Ada B"), emptyList())
        sync.send(190, null, Order().preferring(mapOf("weight" to listOf("b")))) {}
        assertEquals(listOf(false, true, true), listOf(190, 191, null).map { sync.unsent(it, null, Order().preferring(mapOf("weight" to listOf("b")))) })
        assertTrue("\"chosen\":[\"weight\"],\"person\":\"1 Ada B\"," in Box(key).open(packages.last())!!)
    }

    @Test
    fun `a changed profile is sent even if no day has changed`() {
        turnOn()
        for (height in listOf(180.0, 180.0, 181.0)) sync.send(190, Profile(height = height), Order()) {}
        assertEquals(2, packages.size)
        assertTrue("\"profile\":{\"birthday\":null,\"sex\":null,\"height\":181.0," in Box(key).open(packages.last())!!)
    }

    @Test
    fun `after it was turned off nothing is sent, even in the middle`() {
        turnOn()
        onRequest = sync::turnOff
        sync.send(190, null, Order()) {}
        assertEquals(0, packages.size)
    }
}
