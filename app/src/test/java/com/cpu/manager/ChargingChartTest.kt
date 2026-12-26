package com.cpu.manager

import com.cpu.manager.domain.model.ChargingSample
import com.cpu.manager.ui.screens.MAX_CHART_POINTS
import com.cpu.manager.ui.screens.computeChartStats
import com.cpu.manager.ui.screens.downsampleSamples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ChargingChartTest {

    private fun sample(timestampMs: Long, powerWatts: Float) = ChargingSample(
        timestampMs = timestampMs,
        powerWatts = powerWatts,
        voltageVolts = null,
        currentAmps = null,
        batteryPercent = null,
        status = null,
    )

    @Test
    fun `computes chart statistics in one pass`() {
        val samples = listOf(
            sample(1_000L, 2f),
            sample(2_000L, 4f),
            sample(4_000L, 6f),
        )

        val stats = requireNotNull(computeChartStats(samples))

        assertEquals(2f, stats.minPower, 0.001f)
        assertEquals(6f, stats.maxPower, 0.001f)
        assertEquals(4f, stats.averagePower, 0.001f)
        assertEquals(3_000L, stats.durationMs)
        assertNull(computeChartStats(samples.take(1)))
    }

    @Test
    fun `downsamples long series while preserving endpoints`() {
        val samples = (0 until 1_000).map { sample(it * 1_000L, (it % 40).toFloat()) }

        val reduced = downsampleSamples(samples)

        assertEquals(MAX_CHART_POINTS, reduced.size)
        assertSame(samples.first(), reduced.first())
        assertSame(samples.last(), reduced.last())
    }

    @Test
    fun `short series is returned unchanged`() {
        val samples = (0 until 10).map { sample(it * 1_000L, it.toFloat()) }

        assertSame(samples, downsampleSamples(samples))
    }
}
