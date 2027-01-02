package io.github.meldgrove.health.core

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackedTest {
    private fun same(readings: List<Sample>) = assertEquals(readings, unpacked(Metric.HEART_RATE, readings.packed()))

    @Test
    fun `readings come back exactly as they were`() {
        fun one(start: Long, end: Long = start, offset: Int = 0, value: Double = 60.0) = Sample(Metric.HEART_RATE, start, end, offset, value)
        same(emptyList())
        same(listOf(one(1_798_761_600_000, offset = 3600), one(1_798_761_660_000, offset = 3600, value = 61.5), one(1_798_761_661_000, 1_798_761_721_000, -12_600, 0.1)))
        // Before 1970, one that ends before it begins, and two at the same time.
        same(listOf(one(-5), one(-5, -65), one(Long.MAX_VALUE / 4, 0, 50_400)))
        same(listOf(0.0, -0.0, -1.0, 1e300, Double.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY, 4503599627370496.0, 4503599627370497.0, 9007199254740993.0).map { one(0, value = it) })
        val random = Random(1)
        same(List(5000) { one(random.nextLong(1L shl 60), random.nextLong(1L shl 60), random.nextInt(-50_400, 50_400), if (random.nextBoolean()) random.nextInt(250).toDouble() else random.nextDouble()) })
    }

    @Test
    fun `a day with a reading each minute takes a few kilobytes`() {
        assertTrue(List(1440) { Sample(Metric.HEART_RATE, it * MINUTE, it * MINUTE, 3600, 50.0 + it % 90) }.packed().size < 1440 * 5 + 20)
    }
}
