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
    val minFreqKHz: Long,
    val maxFreqKHz: Long,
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
    val isFallbackData: Boolean = false,
    val timestampMs: Long = 0L,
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
    val coreOnlineStates: Map<Int, Boolean> = emptyMap(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "default_system"
        const val BATTERY_SAVER_ID = "preset_battery_saver"
        const val PERFORMANCE_ID = "preset_performance"
    }
}

enum class ApplyStatus {
    APPLIED,
    OVERRIDDEN_BY_SYSTEM,
    FAILED,
    SKIPPED,
}

data class ApplyItemResult(
    val target: String,
    val requestedValue: String,
    val actualValue: String? = null,
    val status: ApplyStatus,
    val message: String? = null,
)

data class ApplyReport(
    val profileName: String,
    val items: List<ApplyItemResult>,
    val rootGranted: Boolean,
) {
    val appliedCount: Int get() = items.count { it.status == ApplyStatus.APPLIED }
    val overriddenCount: Int get() = items.count { it.status == ApplyStatus.OVERRIDDEN_BY_SYSTEM }
    val failedCount: Int get() = items.count { it.status == ApplyStatus.FAILED }
    val isFullyApplied: Boolean get() = rootGranted && failedCount == 0 && overriddenCount == 0
    val hasAnySuccess: Boolean get() = appliedCount > 0 || overriddenCount > 0
}

data class AppSettings(
    val pollingIntervalMs: Long = 1500L,
    val applyOnBoot: Boolean = false,
    val bootDelaySeconds: Int = 20,
    val bootCrashDetected: Boolean = false,
)
