package com.cpu.manager

import com.cpu.manager.data.hardware.SysfsBatchReader
import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.data.shell.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SysfsBatchReaderTest {

    private class FakeShell(
        private val onExec: (String) -> List<String>,
    ) : ShellExecutor {
        val commands = mutableListOf<String>()
        override suspend fun isRootGranted(): Boolean = true
        override suspend fun refreshRootStatus(): Boolean = true
        override suspend fun exec(command: String, asRoot: Boolean): ShellResult {
            commands.add(command)
            return ShellResult(onExec(command))
        }
    }

    private val discoveryLines = listOf(
        "/sys/class/thermal/thermal_zone10|cpuss-0|36700",
    )

    private fun snapshotLines(
        cpu: String,
        cpu0: String,
        cpu1: String,
    ): List<String> = listOf(
        "===STAT===",
        "cpu  $cpu",
        "cpu0 $cpu0",
        "cpu1 $cpu1",
        "===POLICIES===",
        "P:0:related=0 1",
        "P:0:affected=0 1",
        "P:0:gov=uag",
        "P:0:avail_gov=uag powersave performance",
        "P:0:avail_freq=300000 1000000 2000000",
        "P:0:min=300000",
        "P:0:max=2000000",
        "P:0:hw_min=300000",
        "P:0:hw_max=2000000",
        "P:0:cur=1000000",
        "P:4:related=4 5 6 7",
        "P:4:affected=4 5 6 7",
        "P:4:gov=schedutil",
        "P:4:avail_gov=performance schedutil powersave",
        "P:4:avail_freq=500000 1500000 2800000",
        "P:4:min=500000",
        "P:4:max=2800000",
        "P:4:hw_min=500000",
        "P:4:hw_max=2800000",
        "P:4:cur=1500000",
        "===CORES===",
        "C:0:online=1",
        "C:0:cur=1000000",
        "C:1:online=1",
        "C:1:cur=1000000",
        "C:4:online=1",
        "C:4:cur=1500000",
        "C:5:online=1",
        "C:5:cur=1500000",
        "C:6:online=1",
        "C:6:cur=1500000",
        "C:7:online=0",
        "C:7:cur=",
        "===THERMAL===",
        "CPU_TEMP=37000",
    )

    @Test
    fun `discovers clusters, offline cores, thermal zone and battery fallback`() = runTest {
        val shell = FakeShell { command ->
            if ("for z in /sys/class/thermal/thermal_zone*" in command) {
                discoveryLines
            } else {
                snapshotLines(
                    cpu = "100 0 100 800 0 0 0 0",
                    cpu0 = "50 0 50 400 0 0 0 0",
                    cpu1 = "50 0 50 400 0 0 0 0",
                )
            }
        }
        val reader = SysfsBatchReader(shell, batteryTempFallbackProvider = { 31.5f })

        val state = reader.readSystemState(activeProfileId = "profile_battery")

        assertEquals(2, state.clusters.size)
        assertEquals(listOf(0, 1), state.clusters[0].cpuIds)
        assertEquals(listOf(4, 5, 6, 7), state.clusters[1].cpuIds)
        assertEquals("uag", state.clusters[0].currentGovernor)
        assertEquals("Efficiency (Policy 0)", state.clusters[0].name)
        assertEquals("Prime (Policy 4)", state.clusters[1].name)
        assertEquals(2_800_000L, state.clusters[1].hardwareMaxFreqKHz)

        assertEquals(6, state.cores.size)
        val offline = state.cores.first { it.cpuId == 7 }
        assertFalse(offline.isOnline)
        assertTrue(state.cores.filter { it.cpuId != 7 }.all { it.isOnline })

        assertEquals(37.0f, state.thermal.cpuTempCelsius!!, 0.001f)
        assertEquals("cpuss-0", state.thermal.cpuSensorName)
        assertEquals(31.5f, state.thermal.batteryTempCelsius!!, 0.001f)
        assertEquals("BatteryManager", state.thermal.batterySensorName)
        assertEquals("profile_battery", state.activeProfileId)
        assertTrue(state.isRootGranted)
        assertTrue(shell.commands.last().contains("r1 '/sys/class/thermal/thermal_zone10/temp'"))
    }

    @Test
    fun `computes usage from consecutive proc stat samples`() = runTest {
        var tick = 0
        val snapshots = listOf(
            snapshotLines(
                cpu = "100 0 100 800 0 0 0 0",
                cpu0 = "50 0 50 400 0 0 0 0",
                cpu1 = "50 0 50 400 0 0 0 0",
            ),
            snapshotLines(
                cpu = "150 0 150 900 0 0 0 0",
                cpu0 = "100 0 50 450 0 0 0 0",
                cpu1 = "150 0 50 400 0 0 0 0",
            ),
        )
        val shell = FakeShell { command ->
            if ("for z in /sys/class/thermal/thermal_zone*" in command) {
                discoveryLines
            } else {
                snapshots[tick++]
            }
        }
        val reader = SysfsBatchReader(shell, batteryTempFallbackProvider = { null })

        reader.readSystemState(null)
        val second = reader.readSystemState(null)

        assertEquals(50, second.overallUsagePercent)
        assertEquals(50, second.cores.first { it.cpuId == 0 }.usagePercent)
        assertEquals(100, second.cores.first { it.cpuId == 1 }.usagePercent)
    }
}
