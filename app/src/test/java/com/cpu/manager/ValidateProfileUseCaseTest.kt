package com.cpu.manager

import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.usecase.ValidateProfileUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ValidateProfileUseCaseTest {

    private val validator = ValidateProfileUseCase()

    private val sampleCluster = CpuCluster(
        policyId = 0,
        name = "Efficiency (Policy 0)",
        cpuIds = listOf(0, 1),
        currentGovernor = "uag",
        availableGovernors = listOf("uag", "walt", "powersave", "performance"),
        availableFrequenciesKHz = listOf(364_800L, 1_248_000L, 2_265_600L),
        currentMinFreqKHz = 672_000L,
        currentMaxFreqKHz = 2_265_600L,
        hardwareMinFreqKHz = 364_800L,
        hardwareMaxFreqKHz = 2_265_600L,
    )

    @Test
    fun `rejects shell injection in governor and clamps frequencies`() {
        val malicious = CpuProfile(
            id = "test",
            name = "  ",
            clusters = listOf(
                ClusterSetting(
                    policyId = 0,
                    governor = "performance; rm -rf /",
                    minFreqKHz = 5_000_000L,
                    maxFreqKHz = 100_000L,
                ),
            ),
            coreOnlineStates = mapOf(0 to false, 1 to true),
        )

        val clean = validator.sanitize(malicious, listOf(sampleCluster))

        assertEquals("Custom Profile", clean.name)
        assertEquals("uag", clean.clusters[0].governor)
        assertEquals(364_800L, clean.clusters[0].minFreqKHz)
        assertEquals(364_800L, clean.clusters[0].maxFreqKHz)
        assertFalse(clean.coreOnlineStates.containsKey(0))
        assertEquals(true, clean.coreOnlineStates[1])
    }
}
