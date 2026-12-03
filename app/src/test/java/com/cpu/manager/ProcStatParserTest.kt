package com.cpu.manager

import com.cpu.manager.data.hardware.ProcStatParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ProcStatParserTest {

    @Test
    fun `first sample returns zero and second sample computes accurate delta`() {
        val parser = ProcStatParser()
        val tick1 = listOf(
            "cpu  100 0 100 800 0 0 0 0",
            "cpu0 50 0 50 400 0 0 0 0",
            "cpu1 50 0 50 400 0 0 0 0",
        )
        val tick2 = listOf(
            "cpu  150 0 150 900 0 0 0 0", // +100 busy, +100 idle => 50%
            "cpu0 100 0 50 450 0 0 0 0", // +50 busy, +50 idle => 50%
            "cpu1 150 0 50 400 0 0 0 0", // +100 busy, +0 idle => 100%
        )

        val (firstOverall, _) = parser.parse(tick1)
        assertEquals(0, firstOverall)

        val (secondOverall, perCore) = parser.parse(tick2)
        assertEquals(50, secondOverall)
        assertEquals(50, perCore[0])
        assertEquals(100, perCore[1])
    }
}
