package com.cpu.manager.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cpu.manager.CpuManagerApp
import com.cpu.manager.data.foreground.UsageAccess
import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.ChargingMonitorState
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

data class AppListItem(
    val packageName: String,
    val label: String,
)

data class CpuUiState(
    val systemState: SystemCpuState = SystemCpuState(),
    val profiles: List<CpuProfile> = emptyList(),
    val editingProfile: CpuProfile? = null,
    val driftedFields: List<String> = emptyList(),
    val isApplying: Boolean = false,
    val isLoadingInitial: Boolean = true,
    val snackbarMessage: String? = null,
    val appRules: List<AppRule> = emptyList(),
    val launchableApps: List<AppListItem> = emptyList(),
    val usageAccessGranted: Boolean = false,
    val foregroundPackage: String? = null,
    val monitoringActive: Boolean = false,
    val charging: ChargingMonitorState = ChargingMonitorState(),
)

class CpuViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CpuManagerApp).container
    private val hardwareRepository = container.hardwareRepository
    private val profileRepository = container.profileRepository
    private val appRuleRepository = container.appRuleRepository
    private val settingsRepository = container.settingsRepository
    private val applyProfileUseCase = container.applyProfileUseCase
    private val validateProfileUseCase = container.validateProfileUseCase
    private val resolveEffectiveProfileUseCase = container.resolveEffectiveProfileUseCase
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
    private var rulesLoaded = false
    private var hasBackgroundedOnce = false
    private var consecutiveDriftTicks = 0

    init {
        viewModelScope.launch(Dispatchers.IO) {
            // Restart the foreground service if the process was force-stopped while per-app
            // profiles were enabled (START_STICKY covers system kills, not force-stop).
            runCatching {
                if (settingsRepository.settings.first().perAppProfilesEnabled) {
                    container.startPerAppMonitor()
                }
            }
        }
        viewModelScope.launch {
            container.foregroundState.collect { fs ->
                _uiState.update {
                    it.copy(
                        foregroundPackage = fs.packageName,
                        monitoringActive = fs.monitoringActive,
                    )
                }
            }
        }
        viewModelScope.launch {
            container.chargingState.collect { charging ->
                _uiState.update { it.copy(charging = charging) }
            }
        }
        loadLaunchableApps()
        refreshUsageAccess()
    }

    private fun loadLaunchableApps() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val apps = runCatching {
                val pm = app.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(intent, 0)
                    .mapNotNull { ri ->
                        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == app.packageName) return@mapNotNull null
                        val label = runCatching { ri.loadLabel(pm).toString() }.getOrNull()
                        AppListItem(pkg, label?.ifBlank { pkg } ?: pkg)
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase() }
            }.getOrDefault(emptyList())
            _uiState.update { it.copy(launchableApps = apps) }
        }
    }

    fun refreshUsageAccess() {
        _uiState.update { it.copy(usageAccessGranted = UsageAccess.isGranted(getApplication())) }
    }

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
        val profiles = if (!profilesInitialized && _uiState.value.systemState.clusters.isNotEmpty()) {
            profilesInitialized = true
            profileRepository.ensureInitialized(_uiState.value.systemState.clusters)
        } else {
            _uiState.value.profiles.ifEmpty { profileRepository.getProfiles() }
        }
        val rules = if (!rulesLoaded) {
            rulesLoaded = true
            appRuleRepository.getRules()
        } else {
            _uiState.value.appRules
        }

        val settingsNow = settings.value
        val foregroundPkg = container.foregroundState.value.packageName
        val effective = resolveEffectiveProfileUseCase.resolve(
            foregroundPackage = foregroundPkg,
            rules = rules,
            profiles = profiles,
            globalActiveProfileId = activeId,
            perAppEnabled = settingsNow.perAppProfilesEnabled,
        )
        val effectiveProfile = effective?.profile
        val state = hardwareRepository.readSystemState(effectiveProfile?.id)

        val rawDrifts = if (
            state.isRootGranted &&
            effectiveProfile != null &&
            state.clusters.isNotEmpty()
        ) {
            driftDetector.detectDrifts(effectiveProfile, state.clusters)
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
                appRules = rules,
                driftedFields = confirmedDrifts,
                isLoadingInitial = false,
            )
        }
    }

    /**
     * Opt-in charging power monitoring. Backed by [com.cpu.manager.service.ChargingMonitorService]
     * so sampling keeps running with the screen off until the user stops it.
     */
    fun setChargingMonitoring(active: Boolean) {
        if (active) {
            container.startChargingMonitor()
        } else {
            container.stopChargingMonitor()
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
        if (_uiState.value.systemState.clusters.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "CPU sysfs unavailable") }
            return
        }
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
                consecutiveDriftTicks = 0
                refreshOnce()
                val summary = when {
                    !report.rootGranted -> "Root access is required to apply CPU profiles"
                    report.failedCount > 0 -> "Applied '${profile.name}' (${report.failedCount} failed)"
                    else -> "Applied '${profile.name}'"
                }
                _uiState.update {
                    it.copy(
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

    fun setPerAppProfilesEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepository.setPerAppProfilesEnabled(enabled)
            if (enabled) {
                container.startPerAppMonitor()
            } else {
                container.stopPerAppMonitor()
            }
        }
    }

    fun assignAppProfile(packageName: String, label: String, profileId: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val profile = profileId?.let { id -> _uiState.value.profiles.firstOrNull { it.id == id } }
            val cleanProfileId = profile?.id
            val saved = if (cleanProfileId == null) {
                appRuleRepository.deleteRule(packageName)
                true
            } else {
                appRuleRepository.saveRule(
                    AppRule(
                        packageName = packageName,
                        label = label,
                        profileId = cleanProfileId,
                    ),
                )
            }
            val rules = appRuleRepository.getRules()
            val message = when {
                !saved -> "Failed to save app rule"
                cleanProfileId != null -> "Assigned '$label' to ${profile?.name ?: cleanProfileId}"
                else -> "Cleared app rule for $label"
            }
            _uiState.update {
                it.copy(
                    appRules = rules,
                    snackbarMessage = message,
                )
            }
        }
    }

    fun setScreenOffProfileId(profileId: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepository.setScreenOffProfileId(profileId)
        }
    }

    fun startCreateProfile() {
        val clusters = _uiState.value.systemState.clusters
        if (clusters.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "CPU sysfs unavailable") }
            return
        }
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

    fun saveProfile(profile: CpuProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            val state = _uiState.value.systemState
            val sanitized = validateProfileUseCase.sanitize(profile, state.clusters)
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
            if (deleted) {
                appRuleRepository.deleteRulesForProfile(id)
                if (profileRepository.getActiveProfileId() == id) {
                    profileRepository.setActiveProfileId(CpuProfile.DEFAULT_PROFILE_ID)
                }
                if (settings.value.screenOffProfileId == id) {
                    settingsRepository.setScreenOffProfileId(null)
                }
            }
            val updatedList = profileRepository.getProfiles()
            val updatedRules = appRuleRepository.getRules()
            _uiState.update {
                it.copy(
                    profiles = updatedList,
                    appRules = updatedRules,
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
