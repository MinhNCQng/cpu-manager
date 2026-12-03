package com.cpu.manager

import com.cpu.manager.data.hardware.SafeCpuApplier
import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.data.shell.ShellResult
import com.cpu.manager.domain.model.ApplyStatus
import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeCpuApplierTest {

    private class FakeShell(
        private val rooted: Boolean = true,
        private val responseQueue: ArrayDeque<List<String>> = ArrayDeque(),
    ) : ShellExecutor {
        constructor(rooted: Boolean = true, responseLines: List<String>) : this(
            rooted = rooted,
            responseQueue = ArrayDeque(listOf(responseLines)),
        )

        var lastCommand: String = ""
        override suspend fun isRootGranted(): Boolean = rooted
        override suspend fun refreshRootStatus(): Boolean = rooted
        override suspend fun exec(command: String, asRoot: Boolean): ShellResult {
            lastCommand = command
            val lines = if (responseQueue.size > 1) responseQueue.removeFirst() else responseQueue.firstOrNull().orEmpty()
            return ShellResult(0, lines)
        }
    }

    private val cluster0 = CpuCluster(
        policyId = 0,
        name = "Efficiency",
        cpuIds = listOf(0, 1),
        currentGovernor = "powersave",
        availableGovernors = listOf("uag", "powersave", "performance"),
        availableFrequenciesKHz = listOf(364_800L, 1_248_000L, 2_265_600L),
        currentMinFreqKHz = 364_800L,
        currentMaxFreqKHz = 1_248_000L,
        hardwareMinFreqKHz = 364_800L,
        hardwareMaxFreqKHz = 2_265_600L,
    )

    @Test
    fun `writes max before min when new min exceeds current max`() {
        val applier = SafeCpuApplier(FakeShell())
        val profile = CpuProfile(
            id = "perf",
            name = "Perf",
            clusters = listOf(
                ClusterSetting(
                    policyId = 0,
                    governor = "performance",
                    minFreqKHz = 1_800_000L, // > currentMax (1_248_000L)
                    maxFreqKHz = 2_265_600L,
                ),
            ),
        )

        val ops = applier.buildOperations(profile, listOf(cluster0))
        val maxIdx = ops.indexOfFirst { it.id == "p0_max" }
        val minIdx = ops.indexOfFirst { it.id == "p0_min" }

        assertTrue("max must be written before min to avoid EINVAL", maxIdx in 0 until minIdx)
    }

    @Test
    fun `writes min before max without clobbering when lowering range`() {
        val highCluster = cluster0.copy(
            currentMinFreqKHz = 1_500_000L,
            currentMaxFreqKHz = 2_265_600L,
        )
        val applier = SafeCpuApplier(FakeShell())
        val profile = CpuProfile(
            id = "low",
            name = "Low",
            clusters = listOf(
                ClusterSetting(0, "powersave", 800_000L, 1_200_000L),
            ),
        )

        val ops = applier.buildOperations(profile, listOf(highCluster))
        val minIdx = ops.indexOfFirst { it.id == "p0_min" }
        val maxIdx = ops.indexOfFirst { it.id == "p0_max" }

        assertTrue("min must be written before max when lowering", minIdx in 0 until maxIdx)
        assertEquals(null, ops[maxIdx].preCommand)
    }

    @Test
    fun `reports applied, overridden, and failed accurately from read-back`() = runTest {
        val fakeShell = FakeShell(
            rooted = true,
            responseLines = listOf(
                "RES|p0_gov|0|performance",
                "RES|p0_min|0|364800",
                "RES|p0_max|0|1804800", // PowerHAL capped max to 1804800
                "RES|cpu_1_online|1|",  // Kernel blocked offline
            ),
        )
        val applier = SafeCpuApplier(fakeShell)
        val profile = CpuProfile(
            id = "test",
            name = "Test",
            clusters = listOf(
                ClusterSetting(0, "performance", 364_800L, 2_265_600L),
            ),
            coreOnlineStates = mapOf(1 to false),
        )

        val report = applier.apply(profile, listOf(cluster0))

        assertEquals(2, report.appliedCount)
        assertEquals(1, report.overriddenCount)
        assertEquals(1, report.failedCount)
        assertEquals(ApplyStatus.OVERRIDDEN_BY_SYSTEM, report.items.first { it.target.contains("max") }.status)
        assertEquals(ApplyStatus.FAILED, report.items.first { it.target.contains("CPU 1") }.status)
    }

    @Test
    fun `re-verifies transient touch boost mismatch and marks applied once settled`() = runTest {
        val fakeShell = FakeShell(
            rooted = true,
            responseQueue = ArrayDeque(
                listOf(
                    listOf(
                        "RES|p0_gov|0|powersave",
                        "RES|p0_min|0|1344000", // Transient Touch Boost during tap
                        "RES|p0_max|0|1344000",
                    ),
                    listOf(
                        "CHK|p0_min|364800", // Settled after Touch Boost expires
                    ),
                ),
            ),
        )
        val applier = SafeCpuApplier(fakeShell, settleDelayMs = 1L)
        val profile = CpuProfile(
            id = "battery",
            name = "Battery Saver",
            clusters = listOf(ClusterSetting(0, "powersave", 364_800L, 1_344_000L)),
        )

        val report = applier.apply(profile, listOf(cluster0))

        assertEquals(3, report.appliedCount)
        assertEquals(0, report.overriddenCount)
        assertEquals(0, report.failedCount)
    }

    @Test
    fun `emits scaling_setspeed when userspace governor is selected`() {
        val applier = SafeCpuApplier(FakeShell())
        val profile = CpuProfile(
            id = "user",
            name = "Userspace",
            clusters = listOf(ClusterSetting(0, "userspace", 364_800L, 1_248_000L)),
        )

        val ops = applier.buildOperations(profile, listOf(cluster0))
        val setspeed = ops.firstOrNull { it.id == "p0_setspeed" }

        assertEquals("/sys/devices/system/cpu/cpufreq/policy0/scaling_setspeed", setspeed?.path)
        assertEquals("1248000", setspeed?.value)
    }
}
