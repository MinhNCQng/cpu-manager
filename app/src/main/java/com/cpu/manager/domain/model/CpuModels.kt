package com.cpu.manager.domain.model

import kotlinx.serialization.Serializable

data class CpuCluster(
    val policyId: Int,
    val name: String,
    val cpuIds: List<Int>,
    val currentGovernor: String,
    val availableGovernors: List<String>,
    val availableFrequenciesKHz: List<Long>,
    val currentMinFreqKHz: Long,
    val currentMaxFreqKHz: Long,
    val hardwareMinFreqKHz: Long,
    val hardwareMaxFreqKHz: Long,
)

data class CpuCore(
    val cpuId: Int,
    val policyId: Int,
    val currentFreqKHz: Long,
    val usagePercent: Int,
    val isOnline: Boolean,
)

data class ThermalInfo(
    val cpuTempCelsius: Float? = null,
    val cpuSensorName: String? = null,
    val batteryTempCelsius: Float? = null,
    val batterySensorName: String? = null,
)

data class SystemCpuState(
    val overallUsagePercent: Int = 0,
    val thermal: ThermalInfo = ThermalInfo(),
    val clusters: List<CpuCluster> = emptyList(),
    val cores: List<CpuCore> = emptyList(),
    val activeProfileId: String? = null,
    val isRootGranted: Boolean = false,
)

@Serializable
data class ClusterSetting(
    val policyId: Int,
    val governor: String,
    val minFreqKHz: Long,
    val maxFreqKHz: Long,
)

@Serializable
data class CpuProfile(
    val id: String,
    val name: String,
    val description: String = "",
    val isDefault: Boolean = false,
    val clusters: List<ClusterSetting> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "default_system"
        const val BATTERY_SAVER_ID = "preset_battery_saver"
        const val PERFORMANCE_ID = "preset_performance"
    }
}

data class ApplyReport(
    val rootGranted: Boolean,
    val appliedCount: Int = 0,
    val failedCount: Int = 0,
) {
    val hasAnySuccess: Boolean get() = appliedCount > 0
}

@Serializable
data class AppRule(
    val packageName: String,
    val label: String = "",
    val profileId: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class EffectiveProfile(
    val profile: CpuProfile,
    val appPackage: String? = null,
)

data class ForegroundAppState(
    val packageName: String? = null,
    val monitoringActive: Boolean = false,
)

data class AppSettings(
    val pollingIntervalMs: Long = 1500L,
    val applyOnBoot: Boolean = false,
    val bootDelaySeconds: Int = 30,
    val bootCrashDetected: Boolean = false,
    val perAppProfilesEnabled: Boolean = false,
    val appMonitorIntervalMs: Long = 1000L,
    val screenOffProfileId: String? = null,
)
