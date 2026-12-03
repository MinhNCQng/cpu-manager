package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile

/**
 * Compares the active [CpuProfile] against live hardware [CpuCluster] states to detect when
 * the OS / PowerHAL / thermal daemon has overridden applied settings.
 */
class DetectProfileDriftUseCase {

    fun detectDrifts(
        activeProfile: CpuProfile?,
        liveClusters: List<CpuCluster>,
    ): List<String> {
        if (activeProfile == null || liveClusters.isEmpty()) return emptyList()
        val clusterMap = liveClusters.associateBy { it.policyId }
        val drifts = mutableListOf<String>()

        for (setting in activeProfile.clusters) {
            val live = clusterMap[setting.policyId] ?: continue
            if (setting.governor.isNotBlank() && live.currentGovernor != setting.governor) {
                drifts.add("Policy ${setting.policyId} gov: ${setting.governor} → ${live.currentGovernor}")
            }
            if (setting.maxFreqKHz > 0L && live.currentMaxFreqKHz != setting.maxFreqKHz) {
                drifts.add("Policy ${setting.policyId} max: ${formatKHz(setting.maxFreqKHz)} → ${formatKHz(live.currentMaxFreqKHz)}")
            }
            if (setting.minFreqKHz > 0L && live.currentMinFreqKHz != setting.minFreqKHz) {
                drifts.add("Policy ${setting.policyId} min: ${formatKHz(setting.minFreqKHz)} → ${formatKHz(live.currentMinFreqKHz)}")
            }
        }
        return drifts
    }

    private fun formatKHz(khz: Long): String {
        val mhz = khz / 1000.0
        return if (mhz >= 1000.0) "%.2f GHz".format(mhz / 1000.0) else "%.0f MHz".format(mhz)
    }
}
