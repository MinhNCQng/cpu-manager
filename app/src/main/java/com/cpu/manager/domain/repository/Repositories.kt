package com.cpu.manager.domain.repository

import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.SystemCpuState
import kotlinx.coroutines.flow.Flow

interface HardwareRepository {
    suspend fun isRootGranted(): Boolean
    suspend fun refreshRootStatus(): Boolean
    suspend fun readSystemState(activeProfileId: String?): SystemCpuState
    suspend fun applyProfile(
        profile: CpuProfile,
        currentClusters: List<CpuCluster>,
    ): ApplyReport
}

interface ProfileRepository {
    suspend fun ensureInitialized(clusters: List<CpuCluster>): List<CpuProfile>
    suspend fun getProfiles(): List<CpuProfile>
    suspend fun getProfile(id: String): CpuProfile?
    suspend fun saveProfile(profile: CpuProfile): Boolean
    suspend fun deleteProfile(id: String): Boolean
    suspend fun getActiveProfileId(): String?
    suspend fun setActiveProfileId(id: String?)
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setPollingIntervalMs(intervalMs: Long)
    suspend fun setApplyOnBoot(enabled: Boolean)
    suspend fun setBootDelaySeconds(seconds: Int)
    suspend fun markBootApplyInProgress(inProgress: Boolean)
    suspend fun isBootApplyInProgress(): Boolean
    suspend fun markBootCrashDetected(detected: Boolean)
}
