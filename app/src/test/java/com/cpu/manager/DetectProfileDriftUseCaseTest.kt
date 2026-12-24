package com.cpu.manager

import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.usecase.DetectProfileDriftUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectProfileDriftUseCaseTest {

    private val detector = DetectProfileDriftUseCase()

    private val cluster0 = CpuCluster(
        policyId = 0,
        name = "Efficiency",
        cpuIds = listOf(0, 1),
        currentGovernor = "powersave",
        availableGovernors = listOf("uag", "powersave", "performance"),
        availableFrequenciesKHz = listOf(364_800L, 1_344_000L, 2_265_600L),
        currentMinFreqKHz = 364_800L,
        currentMaxFreqKHz = 1_344_000L,
        hardwareMinFreqKHz = 364_800L,
        hardwareMaxFreqKHz = 2_265_600L,
    )

    @Test
    fun `returns empty when live hardware matches active profile`() {
        val profile = CpuProfile(
            id = "battery",
            name = "Battery Saver",
            clusters = listOf(ClusterSetting(0, "powersave", 364_800L, 1_344_000L)),
        )

        assertTrue(detector.detectDrifts(profile, listOf(cluster0)).isEmpty())
    }

    @Test
    fun `detects governor and frequency overrides by system`() {
        val profile = CpuProfile(
            id = "battery",
            name = "Battery Saver",
            clusters = listOf(ClusterSetting(0, "powersave", 364_800L, 1_344_000L)),
        )
        val drifted = cluster0.copy(
            currentGovernor = "uag",
            currentMaxFreqKHz = 2_265_600L,
        )

        val drifts = detector.detectDrifts(profile, listOf(drifted))

        assertEquals(2, drifts.size)
        assertTrue(drifts[0].contains("gov"))
        assertTrue(drifts[1].contains("max"))
    }

    @Test
    fun `ignores stock default profile because vendor caps are expected`() {
        val stockDefault = CpuProfile(
            id = CpuProfile.DEFAULT_PROFILE_ID,
            name = "Stock Default",
            isDefault = true,
            clusters = listOf(ClusterSetting(0, "uag", 364_800L, 2_265_600L)),
        )
        val capped = cluster0.copy(
            currentGovernor = "uag",
            currentMaxFreqKHz = 1_920_000L,
        )

        assertTrue(detector.detectDrifts(stockDefault, listOf(capped)).isEmpty())
    }
}
