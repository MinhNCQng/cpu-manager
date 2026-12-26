package com.cpu.manager

import com.cpu.manager.data.hardware.SafeCpuApplier
import com.cpu.manager.data.shell.ShellExecutor
import com.cpu.manager.data.shell.ShellResult
import com.cpu.manager.data.shell.shellQuote
import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeCpuApplierTest {

    private class FakeShell(
        private val rooted: Boolean = true,
        private val responseLines: List<String> = emptyList(),
    ) : ShellExecutor {
        var execCount: Int = 0
        override suspend fun isRootGranted(): Boolean = rooted
        override suspend fun refreshRootStatus(): Boolean = rooted
        override suspend fun exec(command: String, asRoot: Boolean): ShellResult {
            execCount++
            return ShellResult(responseLines)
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
                    minFreqKHz = 1_800_000L,
                    maxFreqKHz = 2_265_600L,
                ),
            ),
        )

        val ops = applier.buildOperations(profile, listOf(cluster0))
        val maxIdx = ops.indexOfFirst { it.path.endsWith("scaling_max_freq") }
        val minIdx = ops.indexOfFirst { it.path.endsWith("scaling_min_freq") }

        assertTrue("max must be written before min to avoid EINVAL", maxIdx in 0 until minIdx)
    }

    @Test
    fun `writes min before max when lowering range`() {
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
        val minIdx = ops.indexOfFirst { it.path.endsWith("scaling_min_freq") }
        val maxIdx = ops.indexOfFirst { it.path.endsWith("scaling_max_freq") }

        assertTrue("min must be written before max when lowering", minIdx in 0 until maxIdx)
    }

    @Test
    fun `reports applied and failed writes from shell exit codes`() = runTest {
        val applier = SafeCpuApplier(
            FakeShell(
                rooted = true,
                responseLines = listOf("R|0", "R|0", "R|1"),
            ),
        )
        val profile = CpuProfile(
            id = "test",
            name = "Test",
            clusters = listOf(
                ClusterSetting(0, "performance", 364_800L, 2_265_600L),
            ),
        )

        val report = applier.apply(profile, listOf(cluster0))

        assertEquals(2, report.appliedCount)
        assertEquals(1, report.failedCount)
        assertTrue(report.rootGranted)
        assertTrue(report.hasAnySuccess)
    }

    @Test
    fun `counts missing shell responses as failures`() = runTest {
        val applier = SafeCpuApplier(FakeShell(rooted = true, responseLines = listOf("R|0")))
        val profile = CpuProfile(
            id = "test",
            name = "Test",
            clusters = listOf(
                ClusterSetting(0, "performance", 364_800L, 2_265_600L),
            ),
        )

        val report = applier.apply(profile, listOf(cluster0))

        assertEquals(1, report.appliedCount)
        assertEquals(2, report.failedCount)
    }

    @Test
    fun `quotes shell metacharacters in written values`() = runTest {
        var lastCommand: String? = null
        val shell = object : ShellExecutor {
            override suspend fun isRootGranted(): Boolean = true
            override suspend fun refreshRootStatus(): Boolean = true
            override suspend fun exec(command: String, asRoot: Boolean): ShellResult {
                lastCommand = command
                return ShellResult(listOf("R|0", "R|0"))
            }
        }
        val maliciousGovernor = "uag'; rm -rf /; echo '"
        val applier = SafeCpuApplier(shell)
        val profile = CpuProfile(
            id = "evil",
            name = "Evil",
            clusters = listOf(
                ClusterSetting(0, maliciousGovernor, 364_800L, 1_248_000L),
            ),
        )

        applier.apply(profile, listOf(cluster0))

        val command = requireNotNull(lastCommand)
        val quotedValue = shellQuote(maliciousGovernor)
        assertEquals("'uag'\"'\"'; rm -rf /; echo '\"'\"''", quotedValue)
        assertTrue(command.contains("printf '%s\\n' $quotedValue > "))
        assertTrue(command.contains(shellQuote("/sys/devices/system/cpu/cpufreq/policy0/scaling_governor")))
        assertFalse(command.contains("'$maliciousGovernor'"))
    }

    @Test
    fun `returns rootGranted false without executing shell when not rooted`() = runTest {
        val shell = FakeShell(rooted = false)
        val applier = SafeCpuApplier(shell)
        val profile = CpuProfile(
            id = "test",
            name = "Test",
            clusters = listOf(ClusterSetting(0, "powersave", 364_800L, 1_248_000L)),
        )

        val report = applier.apply(profile, listOf(cluster0))

        assertFalse(report.rootGranted)
        assertEquals(0, shell.execCount)
    }

}
