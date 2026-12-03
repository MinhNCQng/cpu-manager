package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import kotlin.math.abs

class ValidateProfileUseCase {
    private val governorRegex = Regex("^[a-zA-Z0-9_-]{1,32}$")

    fun sanitize(profile: CpuProfile, hardwareClusters: List<CpuCluster>): CpuProfile {
        val clusterMap = hardwareClusters.associateBy { it.policyId }

        // Protect cpu0 and the leader (lowest-ID) core of every cluster so cpufreq/policy*
        // directories are never torn down by offlining an entire cluster.
        val protectedCores = buildSet {
            add(0)
            hardwareClusters.forEach { cluster ->
                cluster.cpuIds.minOrNull()?.let { add(it) }
            }
        }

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

        val sanitizedCores = profile.coreOnlineStates
            .filter { (cpuId, online) -> cpuId > 0 && (online || cpuId !in protectedCores) }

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

            // Snap to nearest valid OPP table entry when kernel exposes a real frequency table (> 2 entries)
            val oppTable = hw.availableFrequenciesKHz
            if (oppTable.size > 2) {
                if (minF > 0L) minF = snapToNearest(minF, oppTable)
                if (maxF > 0L) maxF = snapToNearest(maxF, oppTable)
            }
        }

        if (minF > 0L && maxF > 0L && minF > maxF) {
            minF = maxF
        }
        return minF to maxF
    }

    private fun snapToNearest(target: Long, sortedOpps: List<Long>): Long {
        return sortedOpps.minByOrNull { abs(it - target) } ?: target
    }
}
