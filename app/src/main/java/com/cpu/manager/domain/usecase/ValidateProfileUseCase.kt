package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile

class ValidateProfileUseCase {
    private val governorRegex = Regex("^[a-zA-Z0-9_-]{1,32}$")

    fun sanitize(profile: CpuProfile, hardwareClusters: List<CpuCluster>): CpuProfile {
        val clusterMap = hardwareClusters.associateBy { it.policyId }

        val sanitizedClusters = profile.clusters.map { setting ->
            val hw = clusterMap[setting.policyId]
            val cleanGovernor = sanitizeGovernor(setting.governor, hw)
            val (cleanMin, cleanMax) = sanitizeFrequencies(setting, hw)
            setting.copy(
                governor = cleanGovernor,
                minFreqKHz = cleanMin,
                maxFreqKHz = cleanMax,
            )
        }

        // Never allow cpu0 to be marked offline
        val sanitizedCores = profile.coreOnlineStates
            .filterKeys { it > 0 }

        return profile.copy(
            name = profile.name.trim().ifBlank { "Custom Profile" },
            description = profile.description.trim(),
            clusters = sanitizedClusters,
            coreOnlineStates = sanitizedCores,
        )
    }

    private fun sanitizeGovernor(requested: String, hw: CpuCluster?): String {
        val trimmed = requested.trim()
        if (!governorRegex.matches(trimmed)) {
            return hw?.currentGovernor ?: ""
        }
        if (hw != null && hw.availableGovernors.isNotEmpty() && trimmed !in hw.availableGovernors) {
            return hw.currentGovernor
        }
        return trimmed
    }

    private fun sanitizeFrequencies(
        setting: ClusterSetting,
        hw: CpuCluster?,
    ): Pair<Long, Long> {
        var minF = setting.minFreqKHz.coerceAtLeast(0L)
        var maxF = setting.maxFreqKHz.coerceAtLeast(0L)

        if (hw != null) {
            val hwMin = hw.hardwareMinFreqKHz.coerceAtLeast(0L)
            val hwMax = hw.hardwareMaxFreqKHz.coerceAtLeast(hwMin)
            if (minF > 0L) minF = minF.coerceIn(hwMin, hwMax)
            if (maxF > 0L) maxF = maxF.coerceIn(hwMin, hwMax)
        }

        if (minF > 0L && maxF > 0L && minF > maxF) {
            minF = maxF
        }
        return minF to maxF
    }
}
