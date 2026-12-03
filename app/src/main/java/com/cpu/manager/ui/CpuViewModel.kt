package com.cpu.manager.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cpu.manager.CpuManagerApp
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ApplyReport
import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.SystemCpuState
import com.cpu.manager.domain.usecase.DetectProfileDriftUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

data class CpuUiState(
    val systemState: SystemCpuState = SystemCpuState(),
    val profiles: List<CpuProfile> = emptyList(),
    val editingProfile: CpuProfile? = null,
    val lastApplyReport: ApplyReport? = null,
    val driftedFields: List<String> = emptyList(),
    val isApplying: Boolean = false,
    val isLoadingInitial: Boolean = true,
    val snackbarMessage: String? = null,
)

class CpuViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CpuManagerApp).container
    private val hardwareRepository = container.hardwareRepository
    private val profileRepository = container.profileRepository
    private val settingsRepository = container.settingsRepository
    private val applyProfileUseCase = container.applyProfileUseCase
    private val validateProfileUseCase = container.validateProfileUseCase
    private val driftDetector = DetectProfileDriftUseCase()

    private val _uiState = MutableStateFlow(CpuUiState())
    val uiState: StateFlow<CpuUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppSettings(),
    )

    private var monitorJob: Job? = null
    private var profilesInitialized = false
    private var hasBackgroundedOnce = false
    private var consecutiveDriftTicks = 0

    fun setMonitoringActive(active: Boolean) {
        if (active) {
            if (monitorJob?.isActive == true) return
            val shouldRecheckRoot = hasBackgroundedOnce && !_uiState.value.systemState.isRootGranted
            monitorJob = viewModelScope.launch(Dispatchers.IO) {
                if (shouldRecheckRoot) {
                    runCatching { hardwareRepository.refreshRootStatus() }
                }
                while (isActive) {
                    try {
                        refreshOnce()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep monitoring alive on transient read errors
                    }
                    delay(settings.value.pollingIntervalMs)
                }
            }
        } else {
            hasBackgroundedOnce = true
            monitorJob?.cancel()
            monitorJob = null
        }
    }

    private suspend fun refreshOnce() {
        val activeId = profileRepository.getActiveProfileId()
        val state = hardwareRepository.readSystemState(activeId)

        val profiles = if (!profilesInitialized && !state.isFallbackData && state.clusters.isNotEmpty()) {
            profilesInitialized = true
            profileRepository.ensureInitialized(state.clusters)
        } else {
            _uiState.value.profiles.ifEmpty { profileRepository.getProfiles() }
        }

        val activeProfile = profiles.firstOrNull { it.id == activeId }
        val rawDrifts = if (!state.isFallbackData && state.isRootGranted && activeProfile != null) {
            driftDetector.detectDrifts(activeProfile, state.clusters)
        } else {
            emptyList()
        }
        // Require 2 consecutive ticks of drift to ignore transient Touch Boost spikes
        if (rawDrifts.isNotEmpty()) {
            consecutiveDriftTicks++
        } else {
            consecutiveDriftTicks = 0
        }
        val confirmedDrifts = if (consecutiveDriftTicks >= 2) rawDrifts else emptyList()

        _uiState.update {
            it.copy(
                systemState = state,
                profiles = profiles,
                driftedFields = confirmedDrifts,
                isLoadingInitial = false,
            )
        }
    }

    fun recheckRoot() {
        viewModelScope.launch(Dispatchers.IO) {
            val granted = hardwareRepository.refreshRootStatus()
            refreshOnce()
            val msg = if (granted) "Root access granted" else "Root access denied or unavailable"
            _uiState.update { it.copy(snackbarMessage = msg) }
        }
    }

    fun applyProfile(profile: CpuProfile) {
        var started = false
        _uiState.update { current ->
            if (current.isApplying) {
                current
            } else {
                started = true
                current.copy(isApplying = true)
            }
        }
        if (!started) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val report = applyProfileUseCase(
                    profile = profile,
                    currentClusters = _uiState.value.systemState.clusters,
                )
                refreshOnce()
                val summary = when {
                    !report.rootGranted -> "Root access is required to apply CPU profiles"
                    report.isFullyApplied -> "Applied '${profile.name}' (${report.appliedCount}/${report.items.size} verified)"
                    report.overriddenCount > 0 && report.failedCount == 0 ->
                        "Applied '${profile.name}' (${report.overriddenCount} adjusted by system/PowerHAL)"
                    else -> "Applied '${profile.name}': ${report.appliedCount} ok, ${report.overriddenCount} adjusted, ${report.failedCount} failed"
                }
                _uiState.update {
                    it.copy(
                        lastApplyReport = report,
                        snackbarMessage = summary,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Throwable) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to apply profile: ${ex.message ?: "unknown error"}")
                }
            } finally {
                _uiState.update { it.copy(isApplying = false) }
            }
        }
    }

    fun startCreateProfile() {
        val clusters = _uiState.value.systemState.clusters
        val newProfile = CpuProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = "Custom Profile",
            description = "",
            isDefault = false,
            clusters = clusters.map { c ->
                ClusterSetting(
                    policyId = c.policyId,
                    governor = c.currentGovernor,
                    minFreqKHz = c.currentMinFreqKHz,
                    maxFreqKHz = c.currentMaxFreqKHz,
                )
            },
        )
        _uiState.update { it.copy(editingProfile = newProfile) }
    }

    fun startEditProfile(profile: CpuProfile) {
        _uiState.update { it.copy(editingProfile = profile) }
    }

    fun dismissEdit() {
        _uiState.update { it.copy(editingProfile = null) }
    }

    fun dismissApplyReport() {
        _uiState.update { it.copy(lastApplyReport = null) }
    }

    fun saveProfile(profile: CpuProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            val sanitized = validateProfileUseCase.sanitize(profile, _uiState.value.systemState.clusters)
            val ok = profileRepository.saveProfile(sanitized)
            val updatedList = profileRepository.getProfiles()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    editingProfile = null,
                    snackbarMessage = if (ok) "Saved '${sanitized.name}'" else "Failed to save profile",
                )
            }
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = profileRepository.deleteProfile(id)
            if (deleted && profileRepository.getActiveProfileId() == id) {
                profileRepository.setActiveProfileId(CpuProfile.DEFAULT_PROFILE_ID)
            }
            val updatedList = profileRepository.getProfiles()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    snackbarMessage = if (deleted) "Profile deleted" else "Cannot delete default profile",
                )
            }
        }
    }

    fun setPollingIntervalMs(intervalMs: Long) {
        viewModelScope.launch { settingsRepository.setPollingIntervalMs(intervalMs) }
    }

    fun setApplyOnBoot(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setApplyOnBoot(enabled) }
    }

    fun setBootDelaySeconds(seconds: Int) {
        viewModelScope.launch { settingsRepository.setBootDelaySeconds(seconds) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
