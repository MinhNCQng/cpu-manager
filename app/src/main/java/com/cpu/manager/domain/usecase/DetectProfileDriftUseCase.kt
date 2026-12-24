package com.cpu.manager.domain.usecase

import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.formatFrequencyKHz

/**
 * Compares the active [CpuProfile] against live hardware [CpuCluster] states to detect when
 * the OS / PowerHAL / thermal daemon has overridden applied settings.
 */
class DetectProfileDriftUseCase {

    fun detectDrifts(
        activeProfile: CpuProfile?,
        liveClusters: List<CpuCluster>,
    ): List<String> {
        // Stock Default intentionally tracks hardware bounds; vendor PowerHAL caps are not drift.
        if (activeProfile == null || activeProfile.isDefault || liveClusters.isEmpty()) return emptyList()
        val clusterMap = liveClusters.associateBy { it.policyId }
        val drifts = mutableListOf<String>()

        for (setting in activeProfile.clusters) {
            val live = clusterMap[setting.policyId] ?: continue
            if (setting.governor.isNotBlank() && live.currentGovernor != setting.governor) {
                drifts.add("Policy ${setting.policyId} gov: ${setting.governor} → ${live.currentGovernor}")
            }
            if (setting.maxFreqKHz > 0L && live.currentMaxFreqKHz != setting.maxFreqKHz) {
                drifts.add("Policy ${setting.policyId} max: ${formatFrequencyKHz(setting.maxFreqKHz)} → ${formatFrequencyKHz(live.currentMaxFreqKHz)}")
            }
            if (setting.minFreqKHz > 0L && live.currentMinFreqKHz != setting.minFreqKHz) {
                drifts.add("Policy ${setting.policyId} min: ${formatFrequencyKHz(setting.minFreqKHz)} → ${formatFrequencyKHz(live.currentMinFreqKHz)}")
            }
        }
        return drifts
    }
}
