package com.cpu.manager.domain.repository

import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.ChargingReading
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.SystemCpuState
import kotlinx.coroutines.flow.Flow

interface HardwareRepository {
    suspend fun refreshRootStatus(): Boolean
    suspend fun readSystemState(activeProfileId: String?): SystemCpuState
    suspend fun applyProfile(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport
}

interface ChargingRepository {
    suspend fun readChargingReading(): ChargingReading?
}

interface ProfileRepository {
    suspend fun ensureInitialized(clusters: List<CpuCluster>): List<CpuProfile>
    suspend fun resetDefaultProfile(clusters: List<CpuCluster>): CpuProfile?
    suspend fun getProfiles(): List<CpuProfile>
    suspend fun getProfile(id: String): CpuProfile?
    suspend fun saveProfile(profile: CpuProfile): Boolean
    suspend fun deleteProfile(id: String): Boolean
    suspend fun getActiveProfileId(): String?
    suspend fun setActiveProfileId(id: String?)
}

interface AppRuleRepository {
    suspend fun getRules(): List<AppRule>
    suspend fun getRule(packageName: String): AppRule?
    suspend fun saveRule(rule: AppRule): Boolean
    suspend fun deleteRule(packageName: String): Boolean
    suspend fun deleteRulesForProfile(profileId: String): Boolean
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setPollingIntervalMs(intervalMs: Long)
    suspend fun setApplyOnBoot(enabled: Boolean)
    suspend fun setBootDelaySeconds(seconds: Int)
    suspend fun markBootApplyInProgress(inProgress: Boolean)
    suspend fun isBootApplyInProgress(): Boolean
    suspend fun markBootCrashDetected(detected: Boolean)
    suspend fun setPerAppProfilesEnabled(enabled: Boolean)
    suspend fun setAppMonitorIntervalMs(intervalMs: Long)
    suspend fun setScreenOffProfileId(id: String?)
}
